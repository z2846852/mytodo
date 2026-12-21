package com.z2846852.mysoul

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class TodoManagementPairTest {
    @Test fun legacyOrMalformedCapabilitiesNeverPermitPairing() {
        assertFalse(TodoManagementPair.supported(JSONObject()))
        assertFalse(TodoManagementPair.supported(JSONObject().put(TodoManagementPair.FLAG, "true")))
        assertFalse(TodoManagementPair.supported(JSONObject().put(TodoManagementPair.FLAG, false)))
        assertTrue(TodoManagementPair.supported(JSONObject().put(TodoManagementPair.FLAG, true)))
        assertNotEquals("/v1/pair", TodoManagementPair.ROUTE)
    }

    @Test fun requiresExactRoleAndCredentialFormat() {
        val token = "a".repeat(32)
        assertThrows(IllegalArgumentException::class.java) {
            TodoManagementPair.token(JSONObject().put("token", token))
        }
        assertThrows(IllegalArgumentException::class.java) {
            TodoManagementPair.token(JSONObject().put("role", TodoManagementPair.ROLE).put("token", "invalid"))
        }
        assertEquals(token, TodoManagementPair.token(JSONObject().put("role", TodoManagementPair.ROLE).put("token", token)))
    }
}
