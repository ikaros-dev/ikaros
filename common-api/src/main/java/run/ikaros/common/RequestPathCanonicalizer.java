package run.ikaros.common;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;

/**
 * 将 Spring WebFlux 原始请求路径规范化为控制器实际匹配的路径。
 * <p>PathPattern 会解码 percent-encoding 并忽略矩阵参数（{@code ;...}），而
 * {@code ServerHttpRequest.getPath().value()} 返回原始值；安全过滤器必须使用同一
 * 规范化结果，避免通过编码或矩阵参数绕过认证/授权匹配。</p>
 */
public final class RequestPathCanonicalizer {
    private RequestPathCanonicalizer() { }

    public static String canonicalize(String rawPath) {
        if (rawPath == null) return "";
        String[] segments = rawPath.split("/", -1);
        StringBuilder canonical = new StringBuilder(rawPath.length());
        for (int i = 0; i < segments.length; i++) {
            if (i > 0) canonical.append('/');
            String segment = segments[i];
            int parameterStart = segment.indexOf(';');
            if (parameterStart >= 0) segment = segment.substring(0, parameterStart);
            String decoded;
            try {
                decoded = URLDecoder.decode(segment.replace("+", "%2B"), StandardCharsets.UTF_8);
            } catch (IllegalArgumentException invalidEncoding) {
                throw new IllegalArgumentException("请求路径编码不合法", invalidEncoding);
            }
            if (decoded.indexOf('/') >= 0 || decoded.indexOf('\\') >= 0 || decoded.indexOf('\0') >= 0
                || ".".equals(decoded) || "..".equals(decoded)) {
                throw new IllegalArgumentException("请求路径编码不合法");
            }
            canonical.append(decoded);
        }
        return canonical.toString();
    }
}
