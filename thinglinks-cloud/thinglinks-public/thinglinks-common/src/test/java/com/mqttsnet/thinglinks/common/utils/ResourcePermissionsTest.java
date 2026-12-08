package com.mqttsnet.thinglinks.common.utils;

import com.mqttsnet.thinglinks.model.vo.result.ResourceApiVO;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResourcePermissionsTest {
    @Test
    void newTenantsNeedExplicitCarrierGrantsEvenForCompoundResources() {
        assertTrue(ResourcePermissions.requiresExplicitEnterpriseGrant(" card:sim:cardSimInfo:carrierQuery ;general:read "));
        assertTrue(ResourcePermissions.requiresExplicitEnterpriseGrant("card:sim:cardSimInfo:carrierOperate"));
        assertFalse(ResourcePermissions.requiresExplicitEnterpriseGrant("card:sim:cardSimInfo:view"));
    }

    @Test
    void combinesAlternativePermissionsOnlyForTheSameMethodAndPath() {
        ResourceApiVO original = new ResourceApiVO("POST", "/base/test", " read ;write ; read;;");
        var indexed = ResourcePermissions.indexRoutes(List.of(original,
                new ResourceApiVO("post", "/base/test", "share"),
                new ResourceApiVO("DELETE", "/base/test", "delete"),
                new ResourceApiVO("GET", "/base/test", null)), uri -> uri.substring("/base".length()));

        assertEquals(Map.of("/test###POST", Set.of("read", "write", "share"),
                "/test###DELETE", Set.of("delete"), "/test###GET", Set.of()), indexed);
        assertEquals("/base/test", original.getUri());
    }
}
