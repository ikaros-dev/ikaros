package run.ikaros.server.security.authentication.jwt;

/**
 * JWT 令牌用途枚举.
 *
 * <p>用于在签发的 JWT 中写入自定义声明 purpose，将访问令牌、刷新令牌与 TOTP 临时令牌
 * 严格隔离，避免二步验证临时令牌被当作完整访问凭证使用。
 */
public enum JwtTokenPurpose {
    /**
     * 访问令牌，用于常规接口认证.
     */
    ACCESS("access"),
    /**
     * 刷新令牌，仅用于换取新的访问令牌.
     */
    REFRESH("refresh"),
    /**
     * 二步验证临时令牌，仅用于 TOTP 验证接口.
     */
    TOTP("totp");

    /**
     * 写入 JWT 自定义声明 purpose 中的用途取值.
     */
    private final String claimValue;

    JwtTokenPurpose(String claimValue) {
        this.claimValue = claimValue;
    }

    /**
     * 获取写入 JWT 声明中的用途取值.
     *
     * @return 用途取值
     */
    public String getClaimValue() {
        return claimValue;
    }

    /**
     * 根据 JWT 声明中的用途取值解析用途枚举.
     *
     * @param claimValue JWT 声明中的用途取值
     * @return 匹配的用途枚举，无法匹配（含旧令牌缺失声明）时返回 null
     */
    public static JwtTokenPurpose fromClaimValue(String claimValue) {
        for (JwtTokenPurpose purpose : values()) {
            if (purpose.claimValue.equals(claimValue)) {
                return purpose;
            }
        }
        return null;
    }
}
