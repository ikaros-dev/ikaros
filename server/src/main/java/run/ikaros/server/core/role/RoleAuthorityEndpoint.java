package run.ikaros.server.core.role;

import static org.springdoc.core.fn.builders.apiresponse.Builder.responseBuilder;
import static org.springdoc.core.fn.builders.parameter.Builder.parameterBuilder;

import io.swagger.v3.oas.annotations.enums.ParameterIn;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springdoc.core.fn.builders.requestbody.Builder;
import org.springdoc.webflux.core.fn.SpringdocRouteBuilder;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.server.RouterFunction;
import org.springframework.web.reactive.function.server.ServerRequest;
import org.springframework.web.reactive.function.server.ServerResponse;
import reactor.core.publisher.Mono;
import run.ikaros.api.constant.OpenApiConst;
import run.ikaros.api.core.authority.Authority;
import run.ikaros.api.core.role.RoleAuthorityReqParams;
import run.ikaros.api.infra.utils.UuidV7Utils;
import run.ikaros.server.endpoint.CoreEndpoint;
import run.ikaros.server.security.authorization.MasterAuthorityChecker;

/**
 * 角色权限接口，角色权限的授予与回收仅允许 MASTER 调用.
 */
@Slf4j
@Component
public class RoleAuthorityEndpoint implements CoreEndpoint {
    private final RoleAuthorityService roleAuthorityService;

    public RoleAuthorityEndpoint(RoleAuthorityService roleAuthorityService) {
        this.roleAuthorityService = roleAuthorityService;
    }

    @Override
    public RouterFunction<ServerResponse> endpoint() {
        var tag = OpenApiConst.CORE_VERSION + "/role/authority";
        return SpringdocRouteBuilder.route()

            .POST("/role/authorities", this::addAuthoritiesForRole,
                builder -> builder.operationId("AddAuthoritiesForRole")
                    .tag(tag).description("Add authorities for role, only MASTER can.")
                    .requestBody(Builder.requestBodyBuilder()
                        .implementation(RoleAuthorityReqParams.class))
                    .response(responseBuilder()
                        .implementationArray(Authority.class)))

            .DELETE("/role/authorities", this::deleteAuthoritiesForRole,
                builder -> builder.operationId("DeleteAuthoritiesForRole")
                    .tag(tag).description("Delete authorities for role, only MASTER can.")
                    .requestBody(Builder.requestBodyBuilder()
                        .implementation(RoleAuthorityReqParams.class)))

            .GET("/role/authorities/roleId/{roleId}", this::getAuthoritiesForRole,
                builder -> builder.operationId("GetAuthoritiesForRole")
                    .tag(tag).description("Get authorities for role")
                    .parameter(parameterBuilder()
                        .name("roleId").required(true).in(ParameterIn.PATH))
                    .response(responseBuilder()
                        .implementationArray(Authority.class)))

            .build();
    }

    Mono<ServerResponse> addAuthoritiesForRole(ServerRequest serverRequest) {
        return MasterAuthorityChecker.currentAuthentication()
            .flatMap(authentication -> {
                if (!MasterAuthorityChecker.isMaster(authentication)) {
                    return forbidden();
                }
                return serverRequest.bodyToMono(RoleAuthorityReqParams.class)
                    .flatMapMany(roleAuthorityReqParams ->
                        roleAuthorityService.addAuthoritiesForRole(
                            roleAuthorityReqParams.getRoleId(),
                            roleAuthorityReqParams.getAuthorityIds()
                        ))
                    .collectList()
                    .flatMap(authorities -> ServerResponse.ok().bodyValue(authorities));
            });
    }

    Mono<ServerResponse> deleteAuthoritiesForRole(ServerRequest serverRequest) {
        return MasterAuthorityChecker.currentAuthentication()
            .flatMap(authentication -> {
                if (!MasterAuthorityChecker.isMaster(authentication)) {
                    return forbidden();
                }
                return serverRequest.bodyToMono(RoleAuthorityReqParams.class)
                    .flatMapMany(roleAuthorityReqParams ->
                        roleAuthorityService.deleteAuthoritiesForRole(
                            roleAuthorityReqParams.getRoleId(),
                            roleAuthorityReqParams.getAuthorityIds()
                        ))
                    .then(ServerResponse.ok().build());
            });
    }

    Mono<ServerResponse> getAuthoritiesForRole(ServerRequest serverRequest) {
        UUID roleId = UuidV7Utils.fromString(serverRequest.pathVariable("roleId"));
        return roleAuthorityService.getAuthoritiesForRole(roleId)
            .collectList()
            .flatMap(authorities -> ServerResponse.ok().bodyValue(authorities));
    }

    private static Mono<ServerResponse> forbidden() {
        return ServerResponse.status(HttpStatus.FORBIDDEN).build();
    }

}
