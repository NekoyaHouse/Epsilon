package com.github.epsilon.updater;

/**
 * 远端可更新版本的元数据。
 *
 * @param tagName        GitHub Release 的 tag 名称，例如 {@code "2027.2.0"}
 * @param displayVersion 用于展示与比较的规范化版本号
 * @param title          Release 标题
 * @param releaseNotes   Release 更新日志正文
 * @param publishedAt    发布时间（ISO-8601 字符串，可能为空）
 * @param htmlUrl        GitHub Release 页面链接
 * @param assetName      匹配当前加载器与 MC 版本的 JAR 文件名
 * @param downloadUrl    JAR 下载地址
 * @param assetSize      文件大小（字节），未知时为 {@code -1}
 * @param sha256         可选的 SHA-256 校验值（小写十六进制），无校验信息时为 {@code null}
 */
public record UpdateInfo(
        String tagName,
        String displayVersion,
        String title,
        String releaseNotes,
        String publishedAt,
        String htmlUrl,
        String assetName,
        String downloadUrl,
        long assetSize,
        String sha256
) {
}
