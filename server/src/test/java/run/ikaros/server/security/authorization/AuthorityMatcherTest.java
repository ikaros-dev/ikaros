package run.ikaros.server.security.authorization;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import run.ikaros.api.constant.SecurityConst;
import run.ikaros.api.store.enums.AuthorityType;

/**
 * AuthorityMatcher 权限匹配单元测试.
 */
class AuthorityMatcherTest {

    private static final String DIVIDE = SecurityConst.AUTHORITY_DIVIDE;

    private String apiAuthority(String target, String method) {
        return AuthorityType.API.name() + DIVIDE + target + DIVIDE + method;
    }

    @Test
    void anyTargetMatches_requiredTargetPattern_matchesExactTargetAuthority() {
        Set<String> authorities = Set.of(apiAuthority("/api/v1/subject/**", "HTTP_GET"));
        assertThat(AuthorityMatcher.anyTargetMatches(
            authorities, "/api/v1/subject/**", HttpMethod.GET)).isTrue();
        assertThat(AuthorityMatcher.anyTargetMatches(
            authorities, "/api/v1/subject/**", HttpMethod.POST)).isFalse();
    }

    @Test
    void anyTargetMatches_requiredTargetPattern_respectsPathSegmentBoundary() {
        Set<String> singular = Set.of(apiAuthority("/api/v1/subject/**", "HTTP_GET"));
        assertThat(AuthorityMatcher.anyTargetMatches(
            singular, "/api/v1/subjects/**", HttpMethod.GET)).isFalse();
        assertThat(AuthorityMatcher.anyTargetMatches(
            singular, "/api/v1/subject/**", HttpMethod.GET)).isTrue();
    }

    @Test
    void anyTargetMatches_exactAuthorityTarget_doesNotCoverWildcardRequirement() {
        Set<String> exact = Set.of(apiAuthority("/api/v1/subject",
            SecurityConst.Authorization.Authority.HTTP_ALL));
        assertThat(AuthorityMatcher.anyTargetMatches(
            exact, "/api/v1/subject/**", HttpMethod.GET)).isFalse();
        assertThat(AuthorityMatcher.anyTargetMatches(
            exact, "/api/v1/subject", HttpMethod.GET)).isTrue();
    }

    @Test
    void anyTargetMatches_lowerTargetAuthority_doesNotCoverHigherRequirement() {
        Set<String> lower = Set.of(apiAuthority("/api/v1/subject/**",
            SecurityConst.Authorization.Authority.HTTP_ALL));
        assertThat(AuthorityMatcher.anyTargetMatches(
            lower, "/api/v1/**", HttpMethod.GET)).isFalse();
    }

    @Test
    void anyMatches_nullOrEmptyAuthorities_returnsFalse() {
        assertThat(AuthorityMatcher.anyMatches(null, "/api/v1/subject/1", HttpMethod.GET))
            .isFalse();
        assertThat(AuthorityMatcher.anyMatches(List.of(), "/api/v1/subject/1", HttpMethod.GET))
            .isFalse();
        assertThat(AuthorityMatcher.matches("bad", "/api/v1/subject/1", HttpMethod.GET))
            .isFalse();
    }

    @Test
    void isMaster_allTypeAllTargetAllAction() {
        String master = AuthorityType.ALL.name() + DIVIDE + "*" + DIVIDE + "*";
        assertThat(AuthorityMatcher.isMaster(Set.of(master))).isTrue();
        assertThat(AuthorityMatcher.isMaster(Set.of(master, apiAuthority("/api/v1/**", "*"))))
            .isTrue();
        assertThat(AuthorityMatcher.isMaster(
            Set.of(apiAuthority("/api/v1/**",
                SecurityConst.Authorization.Authority.HTTP_ALL)))).isFalse();
        assertThat(AuthorityMatcher.isMaster(null)).isFalse();
    }
}
