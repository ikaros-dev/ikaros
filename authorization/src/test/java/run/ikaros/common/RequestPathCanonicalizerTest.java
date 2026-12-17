package run.ikaros.common;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class RequestPathCanonicalizerTest {
    @Test
    void decodesPercentEncodingAndRemovesMatrixParametersLikePathPattern() {
        assertEquals("/api/users", RequestPathCanonicalizer.canonicalize("/%61pi/users"));
        assertEquals("/api/users", RequestPathCanonicalizer.canonicalize("/api/%75sers"));
        assertEquals("/api/users", RequestPathCanonicalizer.canonicalize("/api;foo/users"));
        assertEquals("/api/admin/search/rebuild",
            RequestPathCanonicalizer.canonicalize("/api/admin;x=/search/rebuild"));
        assertEquals("/api/admin/search/rebuild",
            RequestPathCanonicalizer.canonicalize("/api/admin/search;x=1/rebuild"));
        assertEquals("/api/audit-events", RequestPathCanonicalizer.canonicalize("/api/audit-event%73"));
        assertEquals("/api/resources/a+b", RequestPathCanonicalizer.canonicalize("/api/resources/a+b"));
        assertEquals("/api/users", RequestPathCanonicalizer.canonicalize("/api/users;foo=bar"));
    }

    @Test
    void preservesDoubleSlashAndCaseSoTheyCannotBeMisclassified() {
        assertEquals("/api//users", RequestPathCanonicalizer.canonicalize("/api//users"));
        assertEquals("/API/users", RequestPathCanonicalizer.canonicalize("/API/users"));
    }

    @Test
    void rejectsEncodedSeparatorsDotSegmentsAndMalformedEscapes() {
        assertThrows(IllegalArgumentException.class, () -> RequestPathCanonicalizer.canonicalize("/api/%2e%2e/users"));
        assertThrows(IllegalArgumentException.class, () -> RequestPathCanonicalizer.canonicalize("/api%2Fusers"));
        assertThrows(IllegalArgumentException.class, () -> RequestPathCanonicalizer.canonicalize("/api/%ZZ/users"));
        assertThrows(IllegalArgumentException.class, () -> RequestPathCanonicalizer.canonicalize("/api\\users"));
    }
}
