package com.github.epsilon.updater;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 版本号解析与比较工具。
 *
 * <p>兼容 Epsilon 的 CalVer / SemVer 格式，例如 {@code 2027.1.0}、{@code v2027.1.0}、
 * {@code 2027.1.0-f5b15a53}。同一基础版本号下，正式发行版视为新于带后缀的开发/快照构建。
 */
public class VersionComparator {

    private static final Pattern VERSION_PATTERN = Pattern.compile("^[vV]?(\\d+(?:\\.\\d+)*)(?:[-+](.+))?$");
    private static final Pattern MC_MINOR_PATTERN = Pattern.compile("^(\\d+\\.\\d+)");

    private VersionComparator() {
    }

    /**
     * 判断 {@code candidate} 是否严格新于 {@code current}。
     */
    public static boolean isNewer(String current, String candidate) {
        if (candidate == null || candidate.isBlank()) {
            return false;
        }
        if (current == null || current.isBlank()) {
            return true;
        }

        ParsedVersion cur = parse(current.trim());
        ParsedVersion cand = parse(candidate.trim());
        if (cur == null || cand == null) {
            return !normalize(current).equalsIgnoreCase(normalize(candidate));
        }

        int maxLen = Math.max(cur.numbers.size(), cand.numbers.size());
        for (int i = 0; i < maxLen; i++) {
            int a = i < cur.numbers.size() ? cur.numbers.get(i) : 0;
            int b = i < cand.numbers.size() ? cand.numbers.get(i) : 0;
            if (b != a) {
                return b > a;
            }
        }

        // 基础版本号相同时：当前是带后缀构建（如 2027.1.0-abc1234）而远端是正式版（2027.1.0），提示更新。
        if (cur.hasQualifier() && !cand.hasQualifier()) {
            return true;
        }
        return false;
    }

    /**
     * 规范化版本号（去除前导 {@code v}/{@code V} 与首尾空白）。
     */
    public static String normalize(String version) {
        if (version == null) {
            return "";
        }
        String trimmed = version.trim();
        if (trimmed.length() > 1 && (trimmed.charAt(0) == 'v' || trimmed.charAt(0) == 'V') && Character.isDigit(trimmed.charAt(1))) {
            return trimmed.substring(1);
        }
        return trimmed;
    }

    /**
     * 判断资产文件名是否与当前 Minecraft 版本兼容。
     * 优先匹配完整版本号（例如 {@code 26.4.1}），其次匹配主次版本号（例如 {@code 26.4}）。
     *
     * @return 2 表示精确匹配，1 表示主次版本兼容，0 表示不匹配
     */
    public static int minecraftCompatibilityScore(String assetName, String minecraftVersion) {
        if (assetName == null || minecraftVersion == null || minecraftVersion.isBlank()) {
            return 0;
        }
        String lowerName = assetName.toLowerCase(Locale.ROOT);
        String lowerMc = minecraftVersion.trim().toLowerCase(Locale.ROOT);

        if (lowerName.contains("-" + lowerMc + "-") || lowerName.contains("-" + lowerMc + ".")) {
            return 2;
        }

        Matcher matcher = MC_MINOR_PATTERN.matcher(lowerMc);
        if (matcher.find()) {
            String minor = matcher.group(1);
            if (lowerName.contains("-" + minor + "-")
                    || lowerName.contains("-" + minor + ".")
                    || lowerName.contains("mc" + minor)) {
                return 1;
            }
        }
        return 0;
    }

    private static ParsedVersion parse(String raw) {
        Matcher matcher = VERSION_PATTERN.matcher(raw);
        if (!matcher.matches()) {
            return null;
        }
        String[] parts = matcher.group(1).split("\\.");
        List<Integer> numbers = new ArrayList<>(parts.length);
        for (String part : parts) {
            try {
                numbers.add(Integer.parseInt(part));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return new ParsedVersion(numbers, matcher.group(2));
    }

    private record ParsedVersion(List<Integer> numbers, String qualifier) {
        boolean hasQualifier() {
            return qualifier != null && !qualifier.isBlank();
        }
    }

}
