package run.ikaros.server.core.subsonic;

/**
 * Subsonic 认证失败异常.
 * 用于在 Subsonic 协议请求认证失败时携带标准错误码，供路由层转换为 Subsonic JSON 响应.
 *
 * @author Nekoli
 */
public class SubsonicAuthenticationException extends RuntimeException {

    /**
     * Subsonic 协议中用户名或密码错误的错误码.
     */
    public static final int WRONG_CREDENTIALS_CODE = 40;

    /**
     * 认证失败时对外统一返回的提示，不区分用户不存在与密码错误，避免泄露用户是否存在.
     */
    public static final String WRONG_CREDENTIALS_MESSAGE = "Wrong username or password";

    /**
     * Subsonic 错误码.
     */
    private final int code;

    /**
     * 使用默认的凭据错误码与统一提示构造异常.
     */
    public SubsonicAuthenticationException() {
        this(WRONG_CREDENTIALS_CODE, WRONG_CREDENTIALS_MESSAGE);
    }

    /**
     * 使用指定错误码与提示构造异常.
     *
     * @param code    Subsonic 错误码
     * @param message 错误提示
     */
    public SubsonicAuthenticationException(int code, String message) {
        super(message);
        this.code = code;
    }

    /**
     * 获取 Subsonic 错误码.
     *
     * @return Subsonic 错误码
     */
    public int getCode() {
        return code;
    }
}