package com.aussie.tv.data

import org.json.JSONArray
import org.json.JSONObject

/**
 * Null-safe JSON string helpers.
 *
 * Android's org.json.JSONObject.optString(key) returns the literal 4-character
 * string "null" when a key maps to JSONObject.NULL, bypassing every isBlank()
 * check and fallback. These helpers check isNull() first.
 */
internal fun JSONObject.str(key: String, fallback: String = ""): String =
    if (isNull(key)) fallback else optString(key, fallback)

internal fun JSONObject.strOrNull(key: String): String? =
    if (isNull(key)) null else optString(key, "").trim().takeIf { it.isNotEmpty() }

internal fun JSONArray.str(index: Int, fallback: String = ""): String =
    if (isNull(index)) fallback else optString(index, fallback)

internal fun JSONArray.strOrNull(index: Int): String? =
    if (isNull(index)) null else optString(index, "").trim().takeIf { it.isNotEmpty() }
