package run.ikaros.server.core.subsonic;

import java.util.UUID;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Subsonic 请求上下文，包含认证后的用户信息.
 *
 * @author Nekoli
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class SubsonicContext {
    /**
     * 认证用户的 ID.
     */
    private UUID userId;
    /**
     * 认证用户名.
     */
    private String username;
    /**
     * 是否已通过认证.
     */
    private boolean authenticated;
}