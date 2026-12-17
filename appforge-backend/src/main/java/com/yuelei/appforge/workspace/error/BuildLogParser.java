package com.yuelei.appforge.workspace.error;

import com.yuelei.appforge.exception.BusinessException;
import com.yuelei.appforge.workspace.vue.ProjectTask;
import com.yuelei.appforge.workspace.vue.VueProjectFiles;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析固定镜像的 Vite/Rollup 构建日志。规则按根因分类，不把任何
 * "模块找不到" 都当成依赖问题：相对路径属于源码，裸包名才属于依赖。
 */
public final class BuildLogParser {
    private static final Pattern FILE_LINE =
            Pattern.compile(
                    "(?im)^\\s*(?:docker(?:\\.exe)?\\s*:\\s*)?file:\\s*/project/([^\\s:]+?)(?::(\\d+)(?::(\\d+))?)?\\s*$");
    private static final Pattern UNRESOLVED =
            Pattern.compile(
                    "(?i)(?:could not resolve|failed to resolve(?: import)?)\\s+[\"']([^\"']+)[\"']\\s+from\\s+[\"']([^\"']+)[\"']");
    private static final Pattern IMPORT_LINE =
            Pattern.compile("(?s).*(?:\\bimport\\b|\\bexport\\b|\\bfrom\\b|\\brequire\\b).*");
    private static final int MAX_SNIPPET_CHARS = 900;

    private BuildLogParser() {}

    public static GenerationFailure parse(String log, ProjectTask task, String image) {
        String text = log == null ? "" : log;
        String lower = text.toLowerCase(Locale.ROOT);
        GenerationFailure environment = environment(lower, image);
        if (environment != null) return environment;

        Matcher file = FILE_LINE.matcher(text);
        String sourceFile = null;
        Integer line = null;
        Integer column = null;
        if (file.find()) {
            sourceFile = sourceFile(task, file.group(1));
            line = positiveInt(file.group(2));
            column = positiveInt(file.group(3));
        }

        if (isSyntaxFailure(lower)) {
            Location location = location(task, sourceFile, line, column);
            return source(
                    "SOURCE_SYNTAX_ERROR",
                    "Vue 源码存在语法错误",
                    location,
                    false,
                    "请检查该文件附近的语法后重试，本次未完成的内容不会覆盖已有版本。");
        }

        Matcher unresolved = UNRESOLVED.matcher(text);
        if (unresolved.find()) {
            String specifier = cleanSpecifier(unresolved.group(1));
            String importer = sourceFile(task, stripProjectPrefix(unresolved.group(2)));
            Integer inferredLine =
                    line != null
                            ? line
                            : findImportLine(task, importer, specifier);
            Location location = location(task, importer, inferredLine, null);
            if (isLocalSpecifier(specifier)) {
                return source(
                        "SOURCE_IMPORT_NOT_FOUND",
                        "源码导入路径无法解析：" + specifier,
                        location,
                        false,
                        "请检查该导入路径，确认目标文件存在于本次生成的工程中。");
            }
            return new GenerationFailure(
                    null,
                    "DEPENDENCY",
                    "DEPENDENCY_MISSING",
                    "BUILD",
                    "工程引用了未安装的依赖：" + specifier,
                    location.file(),
                    location.line(),
                    location.column(),
                    location.snippet(),
                    false,
                    "当前模板只支持固定的 Vue、Vue Router 等依赖；请移除该包或改用内置依赖后重试。");
        }

        if (sourceFile != null) {
            Location location = location(task, sourceFile, line, column);
            return source(
                    "SOURCE_COMPILE_ERROR",
                    "Vue 源码编译失败",
                    location,
                    false,
                    "请检查该文件附近的写法后重试，构建日志已保存用于排查。");
        }
        Location location = location(task, sourceFile, line, column);
        return new GenerationFailure(
                null,
                "UNKNOWN",
                "BUILD_UNKNOWN",
                "BUILD",
                "暂未识别的构建错误",
                location.file(),
                location.line(),
                location.column(),
                location.snippet(),
                false,
                "请保留任务编号并稍后重试；如持续出现，请联系管理员查看构建日志。");
    }

    private static GenerationFailure environment(String lower, String image) {
        if (lower.contains("could not resolve entry module")
                || lower.contains("failed to resolve entry"))
            return environmentFailure(
                    "ENV_WORKSPACE_INVALID",
                    "构建工作区不完整，无法找到工程入口",
                    false,
                    "本次生成未能准备完整的工程入口，请重新生成。");
        if (lower.contains("cannot connect to the docker daemon")
                || lower.contains("is the docker daemon running")
                || lower.contains("failed to connect to the docker api")
                || lower.contains("error during connect")
                || lower.contains("dial unix /var/run/docker.sock")
                || lower.contains("open //./pipe/docker_engine"))
            return environmentFailure(
                    "ENV_DOCKER_UNAVAILABLE",
                    "工程构建服务暂不可用",
                    true,
                    "请确认 Docker Desktop 或 Docker Linux 容器引擎已启动，然后重试。");
        if (lower.contains("unable to find image")
                || lower.contains("pull access denied")
                || lower.contains("manifest unknown")
                || lower.contains("no such image")
                || lower.contains("repository does not exist"))
            return environmentFailure(
                    "ENV_IMAGE_MISSING",
                    (image == null || image.isBlank()
                                    ? "固定构建镜像"
                                    : "固定构建镜像 " + image)
                            + " 不可用",
                    false,
                    "请先构建固定 Vue 构建镜像后重试；管理员操作见项目构建文档。");
        if (lower.contains("javascript heap out of memory")
                || lower.contains("heap out of memory")
                || lower.contains("outofmemoryerror")
                || lower.contains("oomkilled")
                || lower.contains("exit code 137"))
            return environmentFailure(
                    "ENV_OUT_OF_MEMORY",
                    "构建容器内存不足",
                    true,
                    "请简化工程后重试；若持续出现，请联系管理员检查构建资源限制。");
        return null;
    }

    private static GenerationFailure environmentFailure(
            String code, String message, boolean retryable, String suggestion) {
        return new GenerationFailure(
                null,
                "ENVIRONMENT",
                code,
                "BUILD",
                message,
                null,
                null,
                null,
                null,
                retryable,
                suggestion);
    }

    private static boolean isSyntaxFailure(String lower) {
        return lower.contains("syntaxerror")
                || lower.contains("unexpected token")
                || lower.contains("parseerror")
                || lower.contains("[vue/compiler-sfc]");
    }

    private static GenerationFailure source(
            String code,
            String message,
            Location location,
            boolean retryable,
            String suggestion) {
        return new GenerationFailure(
                null,
                "SOURCE",
                code,
                "BUILD",
                message,
                location.file(),
                location.line(),
                location.column(),
                location.snippet(),
                retryable,
                suggestion);
    }

    private static String sourceFile(ProjectTask task, String raw) {
        if (task == null || raw == null || raw.isBlank()) return null;
        String path = raw.replace('\\', '/');
        path = stripProjectPrefix(path);
        try {
            VueProjectFiles.sourcePath(path);
        } catch (BusinessException invalid) {
            return null;
        }
        return task.diagnosticSource(path) != null ? path : null;
    }

    private static String stripProjectPrefix(String raw) {
        String path = raw.replace('\\', '/');
        if (path.startsWith("/project/")) return path.substring("/project/".length());
        if (path.startsWith("./")) return path.substring(2);
        return path;
    }

    private static boolean isLocalSpecifier(String specifier) {
        return specifier.startsWith("./")
                || specifier.startsWith("../")
                || specifier.startsWith("@/")
                || specifier.startsWith("/")
                || specifier.startsWith("~/");
    }

    private static String cleanSpecifier(String value) {
        String specifier = value == null ? "" : value.replaceAll("[\\p{Cntrl}]+", " ").trim();
        return specifier.length() <= 160 ? specifier : specifier.substring(0, 157) + "...";
    }

    private static Integer positiveInt(String value) {
        if (value == null || value.isBlank()) return null;
        try {
            int number = Integer.parseInt(value);
            return number > 0 ? number : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private static Location location(
            ProjectTask task, String file, Integer parsedLine, Integer parsedColumn) {
        if (file == null) return new Location(null, null, null, null);
        String content = task.diagnosticSource(file);
        if (content == null) return new Location(file, null, null, null);
        String[] lines = content.split("\\R", -1);
        Integer line = parsedLine;
        if (line != null && (line < 1 || line > lines.length)) line = null;
        Integer column = parsedColumn;
        if (line != null && column != null) {
            int max = lines[line - 1].length() + 1;
            if (column < 1 || column > max) column = null;
        } else if (line == null) {
            column = null;
        }
        String snippet = line == null ? null : snippet(lines, line);
        return new Location(file, line, column, snippet);
    }

    private static Integer findImportLine(ProjectTask task, String file, String specifier) {
        if (task == null || file == null || specifier == null || specifier.isBlank()) return null;
        String content = task.diagnosticSource(file);
        if (content == null) return null;
        String[] lines = content.split("\\R", -1);
        int found = -1;
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index];
            if (!(line.contains("'" + specifier + "'")
                    || line.contains("\"" + specifier + "\"")
                    || line.contains("`" + specifier + "`"))) continue;
            if (!IMPORT_LINE.matcher(line).matches()) continue;
            if (found >= 0) return null;
            found = index + 1;
        }
        return found > 0 ? found : null;
    }

    private static String snippet(String[] lines, int line) {
        int from = Math.max(0, line - 3);
        int to = Math.min(lines.length, line + 2);
        StringBuilder result = new StringBuilder();
        for (int index = from; index < to; index++) {
            if (index > from) result.append('\n');
            if (result.length() + lines[index].length() > MAX_SNIPPET_CHARS) {
                int remain = Math.max(0, MAX_SNIPPET_CHARS - result.length());
                if (remain > 0) result.append(lines[index], 0, Math.min(lines[index].length(), remain));
                result.append("\n...(代码片段已截断)");
                break;
            }
            result.append(lines[index]);
        }
        return result.length() == 0 ? null : result.toString();
    }

    private record Location(String file, Integer line, Integer column, String snippet) {}
}
