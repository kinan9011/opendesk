package de.swovo.opendesk.core.net

import kotlinx.serialization.json.Json

/**
 * The one JSON configuration. Members the app can live without have defaults, unknown members
 * are ignored and an unknown enum value falls back to its default, so a server that grows or
 * trims a field never fails a whole screen (iOS `lenient`).
 */
val ApiJson: Json = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    explicitNulls = false
    encodeDefaults = false
}
