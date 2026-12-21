package com.z2846852.mysoul

import org.json.JSONObject

/** The legacy route can replace the active Think slot; the two routes never fall back. */
internal object TodoManagementPair {
    const val FLAG = "todo_management_pairing_v1"
    const val ROUTE = "/v1/pair/todo"
    const val ROLE = "todo_management_v1"
    const val PREF_ROLE = "pair_role"
    const val PERMISSIONS_ROUTE = "/v1/todo/permissions"
    const val CLASSIFICATION_GRANT = "todo_classification_grant_v1"

    fun supported(info: JSONObject): Boolean = info.opt(FLAG) == true
    fun classificationAllowed(info: JSONObject): Boolean = info.opt(CLASSIFICATION_GRANT) == true
    fun token(response: JSONObject): String {
        require(response.opt("role") == ROLE) { "未取得独立管理授权，原配对不会修改" }
        val value = response.opt("token") as? String ?: throw IllegalArgumentException("管理授权为空")
        require(value.matches(Regex("[a-zA-Z0-9.=_~+/-]{24,512}")))
        return value
    }
}
