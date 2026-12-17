package ai.antigem.data.agent.codex

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class CodexApprovalPolicyTest {
    @Test fun fullAccessKeepsMcpApprovalsAvailable() {
        assertEquals(
            JsonObject(mapOf("granular" to JsonObject(mapOf(
                "sandbox_approval" to JsonPrimitive(false),
                "rules" to JsonPrimitive(false),
                "mcp_elicitations" to JsonPrimitive(true),
                "request_permissions" to JsonPrimitive(false),
                "skill_approval" to JsonPrimitive(false)
            )))),
            CodexPreferences.approvalPolicyJson(CodexPreferences.MODE_FULL)
        )
        assertEquals("danger-full-access", CodexPreferences.sandboxMode(CodexPreferences.MODE_FULL))
    }
}
