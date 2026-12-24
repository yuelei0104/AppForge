package com.yuelei.appforge.workspace.vue;

import com.yuelei.appforge.exception.*;
import com.yuelei.appforge.workspace.FileChangeEvent;
import com.yuelei.appforge.workspace.FileOperation;
import com.yuelei.appforge.workspace.GenerationMode;
import com.yuelei.appforge.workspace.GenerationProgress;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/** 每次调用持有独立工作目录，模型只能操作其源码，不能接触其他应用或构建目录。 */
public final class ProjectTask implements AutoCloseable {
    /** 单个文件事件的内容上限；超过后由前端在 done 时从版本文件补全。 */
    public static final int MAX_FILE_EVENT_BYTES = 128 * 1024;

    final Path root;
    final AtomicBoolean cancelled = new AtomicBoolean();
    final AtomicReference<Process> process = new AtomicReference<>();
    final AtomicReference<String> container = new AtomicReference<>();
    private final Map<String, String> files = new LinkedHashMap<>();
    private final Set<String> read = new HashSet<>();
    private final Instant deadline = Instant.now().plus(Duration.ofMinutes(15));
    private final Consumer<GenerationProgress> progress;
    private final Consumer<FileChangeEvent> onFileChange;
    private final GenerationMode mode;
    private final boolean repairMode;
    private final int maxRepairFiles;
    private final int maxRepairChangedChars;
    private Map<String, String> repairBaseline;
    private final Set<String> repairChangedFiles = new LinkedHashSet<>();
    private long repairChangedChars;
    private volatile boolean repairViolated;
    private volatile String repairViolation = "";
    private volatile String taskId;
    private final List<Runnable> cancelListeners = new CopyOnWriteArrayList<>();
    private boolean listed, sealed;
    private int writes;
    private Map<String, String> result;

    public ProjectTask(Map<String, String> previous, Consumer<GenerationProgress> progress) {
        this(previous, progress, event -> {}, GenerationMode.EDIT, false, 0, 0);
    }

    public ProjectTask(
            Map<String, String> previous,
            Consumer<GenerationProgress> progress,
            Consumer<FileChangeEvent> onFileChange,
            GenerationMode mode) {
        this(previous, progress, onFileChange, mode, false, 0, 0);
    }

    /** 自愈工作区与普通生成共享源码约束，但额外强制可修改范围、文件数和变更规模。 */
    public ProjectTask(
            Map<String, String> previous,
            Consumer<GenerationProgress> progress,
            Consumer<FileChangeEvent> onFileChange,
            GenerationMode mode,
            boolean repairMode,
            int maxRepairFiles,
            int maxRepairChangedChars) {
        this.progress = progress;
        this.onFileChange = onFileChange == null ? event -> {} : onFileChange;
        this.mode = mode == null ? GenerationMode.EDIT : mode;
        this.repairMode = repairMode;
        this.maxRepairFiles = Math.max(1, maxRepairFiles);
        this.maxRepairChangedChars = Math.max(1, maxRepairChangedChars);
        root = createRoot();
        try {
            for (var e : VueProjectFiles.sources(previous).entrySet()) {
                String name = VueProjectFiles.sourcePath(e.getKey());
                String text = VueProjectFiles.normalize(name, e.getValue());
                files.put(name, text);
                writeDisk(name, text);
            }
            if (repairMode) repairBaseline = Map.copyOf(files);
        } catch (Exception error) {
            close();
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "无法创建工程工作目录");
        }
    }

    private static Path createRoot() {
        try {
            return Files.createTempDirectory("appforge-vue-").toAbsolutePath();
        } catch (java.io.IOException e) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "无法创建工程工作目录");
        }
    }

    /** 只回收超过超时宽限期的孤儿工作区；正常任务在 close 中同步删除。 */
    public static int cleanupStaleWorkspaces(Path tempBase, java.time.Duration maxAge) {
        if (tempBase == null || !Files.isDirectory(tempBase)) return 0;
        long cutoff = System.currentTimeMillis() - maxAge.toMillis();
        int removed = 0;
        try (var paths = Files.list(tempBase)) {
            for (Path dir :
                    paths.filter(Files::isDirectory)
                            .filter(path -> path.getFileName().toString().startsWith("appforge-vue-"))
                            .toList()) {
                try {
                    if (Files.getLastModifiedTime(dir).toMillis() >= cutoff) continue;
                    try (var tree = Files.walk(dir)) {
                        for (Path path : tree.sorted(Comparator.reverseOrder()).toList())
                            Files.deleteIfExists(path);
                    }
                    removed++;
                } catch (java.io.IOException error) {
                    // 仍被进程占用的目录留给下一轮清理。
                }
            }
        } catch (java.io.IOException error) {
            return removed;
        }
        return removed;
    }

    public void check() {
        if (cancelled.get())
            throw new com.yuelei.appforge.workspace.AppGenerationService
                    .GenerationStoppedException();
        ThrowUtils.throwIf(Instant.now().isAfter(deadline), ErrorCode.OPERATION_ERROR, "工程生成超时");
    }

    private final AtomicReference<dev.langchain4j.model.chat.response.StreamingHandle> streaming =
            new AtomicReference<>();

    public boolean isCancelled() {
        return cancelled.get();
    }

    public void streaming(dev.langchain4j.model.chat.response.StreamingHandle handle) {
        streaming.set(handle);
        if (cancelled.get()) {
            var active = streaming.getAndSet(null);
            if (active != null) active.cancel();
        }
    }

    public synchronized String source(String path) {
        check();
        VueProjectFiles.sourcePath(path);
        return files.get(path);
    }

    public void event(String id, String operation, String path, String state, String message) {
        check();
        progress.accept(new GenerationProgress(id, operation, path, state, message));
    }

    public void event(
            String id,
            String operation,
            String path,
            String state,
            String message,
            int addedLines,
            int removedLines,
            String diff) {
        check();
        progress.accept(
                new GenerationProgress(
                        id, operation, path, state, message, addedLines, removedLines, diff));
    }

    public synchronized String directory() {
        check();
        listed = true;
        return cn.hutool.json.JSONUtil.toJsonStr(
                Map.of(
                        "files",
                        files.keySet(),
                        "packageJson",
                        VueProjectFiles.PACKAGE,
                        "viteConfig",
                        VueProjectFiles.CONFIG));
    }

    public synchronized String read(String name) {
        check();
        VueProjectFiles.sourcePath(name);
        ThrowUtils.throwIf(!files.containsKey(name), ErrorCode.PARAMS_ERROR, "文件不存在");
        read.add(name);
        return files.get(name);
    }

    private void editing(String name) {
        check();
        VueProjectFiles.sourcePath(name);
        ThrowUtils.throwIf(sealed, ErrorCode.OPERATION_ERROR, "工程已进入构建阶段");
        if (mode == GenerationMode.CREATE) {
            ThrowUtils.throwIf(
                    files.containsKey(name),
                    ErrorCode.PARAMS_ERROR,
                    "创建模式不能覆盖已有工程文件");
            return;
        }
        ThrowUtils.throwIf(
                files.containsKey(name) && (!listed || !read.contains(name)),
                ErrorCode.PARAMS_ERROR,
                "修改现有文件前必须读取目录和该文件");
    }

    public synchronized String write(String name, String content) {
        editing(name);
        boolean exists = files.containsKey(name);
        String text = VueProjectFiles.normalize(name, content);
        checkRepairWrite(name, text, createRepairAfter(name, text));
        store(name, text);
        refreshRepairStats();
        emitFile(name, exists ? FileOperation.UPDATE : FileOperation.CREATE, text);
        return "文件已保存";
    }

    public synchronized String modify(String name, String before, String after) {
        editing(name);
        String old = files.get(name);
        ThrowUtils.throwIf(
                old == null
                        || before == null
                        || before.isEmpty()
                        || after == null
                        || old.indexOf(before) < 0
                        || old.indexOf(before) != old.lastIndexOf(before),
                ErrorCode.PARAMS_ERROR,
                "待替换文本必须在文件中唯一匹配");
        String text = VueProjectFiles.normalize(name, old.replace(before, after));
        checkRepairWrite(name, text, createRepairAfter(name, text));
        store(name, text);
        refreshRepairStats();
        emitFile(name, FileOperation.UPDATE, text);
        return "文件已保存";
    }

    public synchronized String delete(String name) {
        editing(name);
        ThrowUtils.throwIf(mode == GenerationMode.CREATE, ErrorCode.PARAMS_ERROR, "创建模式不能删除文件");
        ThrowUtils.throwIf(!files.containsKey(name), ErrorCode.PARAMS_ERROR, "文件不存在");
        Map<String, String> after = new LinkedHashMap<>(files);
        after.remove(name);
        checkRepairWrite(name, null, after);
        String fileName = Path.of(name).getFileName().toString().toLowerCase(Locale.ROOT);
        ThrowUtils.throwIf(
                Set.of(
                                "package.json",
                                "package-lock.json",
                                "yarn.lock",
                                "pnpm-lock.yaml",
                                "vite.config.js",
                                "vite.config.ts",
                                "vue.config.js",
                                "tsconfig.json",
                                "tsconfig.app.json",
                                "tsconfig.node.json",
                                "index.html",
                                "main.js",
                                "main.ts",
                                "app.vue",
                                ".gitignore",
                                "readme.md")
                        .contains(fileName),
                ErrorCode.PARAMS_ERROR,
                "不允许删除重要文件");
        try {
            Files.delete(root.resolve(name));
            files.remove(name);
            refreshRepairStats();
            writes++;
            emitFile(name, FileOperation.DELETE, null);
            return "文件已删除";
        } catch (java.io.IOException e) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "删除文件失败");
        }
    }

    /** 统一做预算校验、落盘和记账，避免 modify 复用 write 时重复发送事件。 */
    private void store(String name, String text) {
        int count = files.size() + (files.containsKey(name) ? 0 : 1);
        long size =
                files.values().stream().mapToLong(String::length).sum()
                        - files.getOrDefault(name, "").length()
                        + text.length();
        ThrowUtils.throwIf(
                count > VueProjectFiles.MAX_FILES || size > VueProjectFiles.MAX_SOURCE,
                ErrorCode.PARAMS_ERROR,
                "工程超出文件数量或内容预算");
        writeDisk(name, text);
        files.put(name, text);
        writes++;
    }

    private void emitFile(String name, FileOperation operation, String content) {
        if (cancelled.get()) return;
        boolean truncated =
                content != null
                        && content.getBytes(StandardCharsets.UTF_8).length
                                > MAX_FILE_EVENT_BYTES;
        onFileChange.accept(
                new FileChangeEvent(name, operation, truncated ? null : content, truncated));
    }

    private void writeDisk(String name, String text) {
        Path target = root.resolve(name).normalize();
        ThrowUtils.throwIf(!target.startsWith(root), ErrorCode.PARAMS_ERROR, "文件路径无效");
        try {
            Files.createDirectories(target.getParent());
            for (Path p = target; p != null && p.startsWith(root); p = p.getParent())
                ThrowUtils.throwIf(Files.isSymbolicLink(p), ErrorCode.PARAMS_ERROR, "不允许符号链接");
            Files.writeString(target, text);
        } catch (java.io.IOException e) {
            throw new BusinessException(ErrorCode.OPERATION_ERROR, "写入文件失败");
        }
    }

    public synchronized Map<String, String> seal() {
        check();
        ThrowUtils.throwIf(writes == 0, ErrorCode.OPERATION_ERROR, "模型未通过文件工具保存工程");
        VueProjectFiles.validateSources(files);
        sealed = true;
        return Map.copyOf(files);
    }

    public synchronized void complete(Map<String, String> runtime) {
        check();
        Map<String, String> combined = new LinkedHashMap<>(files);
        combined.putAll(runtime);
        VueProjectFiles.validate(combined);
        result = Map.copyOf(combined);
    }

    public synchronized Map<String, String> result() {
        check();
        ThrowUtils.throwIf(result == null, ErrorCode.OPERATION_ERROR, "工程尚未构建完成");
        return result;
    }

    /** 自愈成功后只把结果交给原任务用于提交；失败工作区本身不被修改。 */
    public synchronized void completeRepair(
            Map<String, String> repairedSources, Map<String, String> runtime) {
        check();
        Map<String, String> sources = VueProjectFiles.sources(repairedSources);
        VueProjectFiles.validateSources(sources);
        Map<String, String> combined = new LinkedHashMap<>(sources);
        combined.putAll(runtime);
        VueProjectFiles.validate(combined);
        result = Map.copyOf(combined);
    }

    /** 当前工作区的源码快照，供自愈快照和输入快照使用。 */
    public synchronized Map<String, String> sourceSnapshot() {
        return Map.copyOf(files);
    }

    public boolean repairMode() {
        return repairMode;
    }

    public synchronized boolean repairPolicyViolated() {
        return repairViolated;
    }

    public synchronized String repairViolation() {
        return repairViolation;
    }

    public synchronized Set<String> repairChangedFiles() {
        return Set.copyOf(repairChangedFiles);
    }

    public synchronized long repairChangedChars() {
        return repairChangedChars;
    }

    public String taskId() {
        return taskId;
    }

    public void taskId(String id) {
        this.taskId = id;
    }

    public void onCancel(Runnable listener) {
        if (listener == null) return;
        cancelListeners.add(listener);
        if (cancelled.get()) listener.run();
    }

    /** 仅自愈任务使用：与修复前快照比较，程序计算修改范围。 */
    private void checkRepairWrite(String name, String content, Map<String, String> after) {
        if (!repairMode) return;
        if (!repairEditable(name)) {
            throw repairViolation("自愈模式不允许修改该文件：" + name);
        }
        RepairStats stats = repairStats(after);
        if (stats.files > maxRepairFiles) {
            throw repairViolation(
                    "自愈修改超过允许的文件数（最多 " + maxRepairFiles + " 个）");
        }
        if (stats.chars > maxRepairChangedChars) {
            throw repairViolation(
                    "自愈修改超过允许的变更规模（最多 " + maxRepairChangedChars + " 字符）");
        }
    }

    private boolean repairEditable(String name) {
        return "index.html".equals(name) || name.startsWith("src/");
    }

    private BusinessException repairViolation(String message) {
        repairViolated = true;
        repairViolation = message;
        return new BusinessException(ErrorCode.PARAMS_ERROR, message);
    }

    private Map<String, String> createRepairAfter(String name, String content) {
        Map<String, String> after = new LinkedHashMap<>(files);
        after.put(name, content);
        return after;
    }

    private RepairStats repairStats(Map<String, String> after) {
        if (!repairMode) return new RepairStats(0, 0);
        Set<String> keys = new HashSet<>(repairBaseline.keySet());
        keys.addAll(after.keySet());
        int changedFiles = 0;
        long changedChars = 0;
        for (String key : keys) {
            String before = repairBaseline.get(key);
            String now = after.get(key);
            if (Objects.equals(before, now)) continue;
            changedFiles++;
            changedChars += changeSpan(before, now);
        }
        return new RepairStats(changedFiles, changedChars);
    }

    private void refreshRepairStats() {
        if (!repairMode) return;
        Set<String> keys = new HashSet<>(repairBaseline.keySet());
        keys.addAll(files.keySet());
        repairChangedFiles.clear();
        long changedChars = 0;
        for (String key : keys) {
            String before = repairBaseline.get(key);
            String now = files.get(key);
            if (Objects.equals(before, now)) continue;
            repairChangedFiles.add(key);
            changedChars += changeSpan(before, now);
        }
        repairChangedChars = changedChars;
    }

    private static long changeSpan(String before, String after) {
        String left = before == null ? "" : before;
        String right = after == null ? "" : after;
        if (left.equals(right)) return 0;
        String[] leftLines = left.split("\n", -1);
        String[] rightLines = right.split("\n", -1);
        if ((long) leftLines.length * rightLines.length <= 1_000_000) {
            return lineChangeSpan(leftLines, rightLines);
        }
        return textChangeSpan(left, right);
    }

    /** 先按行找最长公共子序列，再只在真正变化的行块内统计新增/删除字符。 */
    private static long lineChangeSpan(String[] left, String[] right) {
        int rows = left.length;
        int columns = right.length;
        int[][] lcs = new int[rows + 1][columns + 1];
        for (int i = 1; i <= rows; i++) {
            for (int j = 1; j <= columns; j++) {
                lcs[i][j] =
                        left[i - 1].equals(right[j - 1])
                                ? lcs[i - 1][j - 1] + 1
                                : Math.max(lcs[i - 1][j], lcs[i][j - 1]);
            }
        }
        List<int[]> matches = new ArrayList<>();
        int i = rows;
        int j = columns;
        while (i > 0 && j > 0) {
            if (left[i - 1].equals(right[j - 1])) {
                matches.add(new int[] {i - 1, j - 1});
                i--;
                j--;
            } else if (lcs[i - 1][j] >= lcs[i][j - 1]) {
                i--;
            } else {
                j--;
            }
        }
        Collections.reverse(matches);
        long changed = 0;
        int leftStart = 0;
        int rightStart = 0;
        for (int[] match : matches) {
            if (leftStart < match[0] || rightStart < match[1]) {
                changed +=
                        textChangeSpan(
                                joinLines(left, leftStart, match[0]),
                                joinLines(right, rightStart, match[1]));
            }
            leftStart = match[0] + 1;
            rightStart = match[1] + 1;
        }
        if (leftStart < rows || rightStart < columns) {
            changed +=
                    textChangeSpan(
                            joinLines(left, leftStart, rows),
                            joinLines(right, rightStart, columns));
        }
        return changed;
    }

    private static String joinLines(String[] lines, int from, int to) {
        if (from >= to) return "";
        return String.join("\n", Arrays.copyOfRange(lines, from, to));
    }

    private static long textChangeSpan(String before, String after) {
        String left = before == null ? "" : before;
        String right = after == null ? "" : after;
        if (left.equals(right)) return 0;
        int prefix = 0;
        int limit = Math.min(left.length(), right.length());
        while (prefix < limit && left.charAt(prefix) == right.charAt(prefix)) prefix++;
        int suffix = 0;
        int maxSuffix = Math.min(left.length(), right.length()) - prefix;
        while (suffix < maxSuffix
                && left.charAt(left.length() - 1 - suffix)
                        == right.charAt(right.length() - 1 - suffix)) suffix++;
        return (long) (left.length() - prefix - suffix) + (right.length() - prefix - suffix);
    }

    private record RepairStats(int files, long chars) {}

    /**
     * 读取本次失败工作区中的源码，仅用于构建错误定位。与工具读取不同，它不检查
     * 取消或超时，否则超时后的诊断就拿不到本次工作区的代码。
     */
    public synchronized String diagnosticSource(String path) {
        VueProjectFiles.sourcePath(path);
        return files.get(path);
    }

    /** 供生成服务在关闭临时目录前保存构建证据。 */
    public String buildLog() {
        Path log = root.resolve(".build-build.log");
        if (!Files.isRegularFile(log)) return null;
        try {
            return Files.readString(log, StandardCharsets.UTF_8);
        } catch (java.io.IOException ignored) {
            return null;
        }
    }

    public void cancel() {
        cancelled.set(true);
        var handle = streaming.getAndSet(null);
        if (handle != null) handle.cancel();
        Process active = process.get();
        if (active != null) active.destroyForcibly();
        for (Runnable listener : cancelListeners) {
            try {
                listener.run();
            } catch (RuntimeException ignored) {
                /* 取消清理不能因单个子任务已结束而中断。 */
            }
        }
    }

    @Override
    public synchronized void close() {
        cancel();
        try (var paths = Files.walk(root)) {
            for (Path p : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(p);
        } catch (java.io.IOException ignored) {
            /* 已停止的临时构建目录不作为预览或发布来源。 */
        }
    }
}
