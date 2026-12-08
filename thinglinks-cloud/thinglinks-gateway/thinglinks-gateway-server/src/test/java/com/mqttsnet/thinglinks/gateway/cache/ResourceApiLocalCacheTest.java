package com.mqttsnet.thinglinks.gateway.cache;

import com.mqttsnet.thinglinks.system.facade.DefResourceFacade;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ResourceApiLocalCacheTest {
    @Test
    void successfulEmptyTableReplacesLastSnapshotAndAnOutageDoesNot() {
        var facade = mock(DefResourceFacade.class);
        Map<String, Set<String>> rules = Map.of("/resource###GET", Set.of("read"));
        when(facade.listAllApi()).thenReturn(rules).thenThrow(new IllegalStateException("unavailable")).thenReturn(Map.of());
        var cache = new ResourceApiLocalCache(facade);
        cache.refresh();
        cache.refresh();
        assertEquals(List.of(Set.of("read")), cache.matchingPermissions("GET", "/resource", false));
        cache.refresh();
        assertTrue(cache.matchingPermissions("GET", "/resource", false).isEmpty());
        verify(facade, times(3)).listAllApi();
    }

    @Test
    void initialFailureCanRetryWithoutPublishingAnEmptySnapshot() {
        var facade = mock(DefResourceFacade.class);
        when(facade.listAllApi()).thenThrow(new IllegalStateException("unavailable")).thenReturn(Map.of());
        var cache = new ResourceApiLocalCache(facade);
        assertThrows(IllegalStateException.class, () -> cache.matchingPermissions("GET", "/resource", false));
        assertTrue(cache.matchingPermissions("GET", "/resource", false).isEmpty());
        assertTrue(cache.matchingPermissions("GET", "/resource", false).isEmpty());
        verify(facade, times(2)).listAllApi();
    }
    @Test
    void intersectingRulesRemainSeparateAndOnlyOrdinaryRequestsUseAllOrNamedTemplates() {
        var facade = mock(DefResourceFacade.class);
        when(facade.listAllApi()).thenReturn(Map.of(
                "/item/42###GET", Set.of("exact"),
                "/item/42###get", Set.of("additional"),
                "/item/{id}###GET", Set.of("number"),
                "/item/{action}###GET", Set.of("named"),
                "/item/**###ALL", Set.of("all"),
                "/*/42###GET", Set.of("wildcard"),
                "/item/42###POST", Set.of()));
        var cache = new ResourceApiLocalCache(facade);
        assertEquals(Set.of(Set.of("exact"), Set.of("additional"), Set.of("number"), Set.of("named"),
                Set.of("all"), Set.of("wildcard")), Set.copyOf(cache.matchingPermissions("GET", "/item/42", false)));
        assertEquals(Set.of(Set.of("exact"), Set.of("additional"), Set.of("number")),
                Set.copyOf(cache.matchingPermissions("GET", "/item/42", true)));
        assertTrue(cache.matchingPermissions("GET", "/item/namedOperation", true).isEmpty());
        assertEquals(List.of(Set.of()), cache.matchingPermissions("POST", "/item/42", true));
    }

    @Test
    void indexPreservesSpringPathSegmentsAndCatchAllAtThePrefixItself() {
        var facade = mock(DefResourceFacade.class);
        when(facade.listAllApi()).thenReturn(Map.of(
                "/service/foo###GET", Set.of("read"),
                "/service/**###GET", Set.of("tree"),
                "/service/{id}###GET", Set.of("item"),
                "/service/dept/{id}###GET", Set.of("department")));
        var cache = new ResourceApiLocalCache(facade);
        assertEquals(Set.of(Set.of("read"), Set.of("tree"), Set.of("item")),
                Set.copyOf(cache.matchingPermissions("GET", "/s%65rvice/fo%6F;version=2", false)));
        assertTrue(cache.matchingPermissions("GET", "/service%2Ffoo", false).isEmpty());
        assertEquals(List.of(Set.of("tree")), cache.matchingPermissions("GET", "/service", false));
        assertEquals(Set.of(Set.of("department"), Set.of("tree")),
                Set.copyOf(cache.matchingPermissions("GET", "/service/dept/17", false)));
        assertTrue(cache.matchingPermissions("POST", "/service/foo", false).isEmpty());
    }
    @Test
    void malformedTemplateFailsClosedOnlyForTheMethodAndModeThatWouldEvaluateIt() {
        var facade = mock(DefResourceFacade.class);
        when(facade.listAllApi()).thenReturn(Map.of(
                "/service/{invalid###GET", Set.of("broken"),
                "/service/action###GET", Set.of("read"),
                "/service/action###POST", Set.of("write")));
        var cache = new ResourceApiLocalCache(facade);
        assertThrows(IllegalStateException.class, () -> cache.matchingPermissions("GET", "/service/action", false));
        assertEquals(List.of(Set.of("read")), cache.matchingPermissions("GET", "/service/action", true));
        assertEquals(List.of(Set.of("write")), cache.matchingPermissions("POST", "/service/action", false));
    }
}
