package com.mqttsnet.thinglinks.common.utils;

import cn.hutool.crypto.digest.DigestUtil;

/**
 * MCP 凭证摘要。
 *
 * <p>凭证在库里以 SHA-256 存储，缓存 key 也用同一个摘要。两处各写一份 {@code sha256Hex} 的话，
 * 哪天有人改了其中一处的算法或编码，表现是<b>缓存永远不命中</b>或<b>清理清不掉</b>——
 * 两种都不报错，只是悄悄退化。所以摘要只有这一个出口。
 *
 * <p>这里用的是<b>不加盐的快速摘要</b>，与密码哈希（BCrypt/Argon2）的取舍不同：
 * 凭证是 32 位随机串、不是人选的口令，没有字典攻击面，而校验在每个请求的关键路径上，
 * 慢哈希会把鉴权变成瓶颈。
 *
 * @author mqttsnet
 * @date 2026-08-17
 */
public final class McpCredentialHasher {

    private McpCredentialHasher() {
    }

    /**
     * @param plainCredential 明文凭证
     * @return SHA-256 十六进制摘要；入参为空时返回 {@code null}
     */
    public static String hash(String plainCredential) {
        if (plainCredential == null || plainCredential.isEmpty()) {
            return null;
        }
        return DigestUtil.sha256Hex(plainCredential);
    }
}
