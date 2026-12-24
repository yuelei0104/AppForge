package com.yuelei.appforge.workspace.vue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 工具调用的小型行级差异，仅用于展示；超过上限时截断，不影响文件内容。 */
final class TextDiff {
    private static final int MAX_DIFF_CHARS = 12_000;
    private static final int MAX_DIFF_LINES = 240;

    record Diff(int addedLines, int removedLines, String text) {}

    private TextDiff() {}

    static Diff compute(String before, String after) {
        String left = before == null ? "" : before;
        String right = after == null ? "" : after;
        if (left.equals(right)) return new Diff(0, 0, null);
        String[] a = left.split("\n", -1);
        String[] b = right.split("\n", -1);
        if ((long) a.length * b.length > 1_000_000) return fallback(a, b);
        int[][] lcs = new int[a.length + 1][b.length + 1];
        for (int i = 1; i <= a.length; i++)
            for (int j = 1; j <= b.length; j++)
                lcs[i][j] =
                        a[i - 1].equals(b[j - 1])
                                ? lcs[i - 1][j - 1] + 1
                                : Math.max(lcs[i - 1][j], lcs[i][j - 1]);
        List<String> lines = new ArrayList<>();
        int i = a.length;
        int j = b.length;
        int added = 0;
        int removed = 0;
        while (i > 0 || j > 0) {
            if (i > 0 && j > 0 && a[i - 1].equals(b[j - 1])) {
                lines.add(" " + a[i - 1]);
                i--;
                j--;
            } else if (j > 0 && (i == 0 || lcs[i][j - 1] >= lcs[i - 1][j])) {
                lines.add("+" + b[j - 1]);
                added++;
                j--;
            } else {
                lines.add("-" + a[i - 1]);
                removed++;
                i--;
            }
        }
        Collections.reverse(lines);
        return pack(added, removed, lines);
    }

    private static Diff fallback(String[] a, String[] b) {
        int prefix = 0;
        int suffix = 0;
        while (prefix < a.length && prefix < b.length && a[prefix].equals(b[prefix])) prefix++;
        while (suffix < a.length - prefix
                && suffix < b.length - prefix
                && a[a.length - 1 - suffix].equals(b[b.length - 1 - suffix])) suffix++;
        List<String> lines = new ArrayList<>();
        int removed = a.length - prefix - suffix;
        int added = b.length - prefix - suffix;
        for (int i = prefix; i < a.length - suffix; i++) lines.add("-" + a[i]);
        for (int i = prefix; i < b.length - suffix; i++) lines.add("+" + b[i]);
        return pack(added, removed, lines);
    }

    private static Diff pack(int added, int removed, List<String> lines) {
        StringBuilder text = new StringBuilder();
        int included = 0;
        for (String line : lines) {
            if (included >= MAX_DIFF_LINES || text.length() + line.length() + 1 > MAX_DIFF_CHARS) {
                text.append("\n… 差异已截断");
                break;
            }
            text.append(line).append('\n');
            included++;
        }
        return new Diff(added, removed, text.toString().stripTrailing());
    }
}
