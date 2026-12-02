package de.swovo.opendesk.core.settings.botlook

/** One filled path: a part of [BotParts] by name, its fill (null takes the group's: the ink) and its opacity (null is opaque, otherwise as the SVG writes it: `.45`). */
data class SceneLayer(val part: String, val fill: String?, val opacity: String?)

/** A look resolved into what is drawn (the twin of `scene` in `internal/ai/bots/render.go`): shared by the painter and by the SVG the fixtures check. */
data class BotScene(
    val color: String, val to: String, val gradient: Boolean, val background: SceneLayer?, val body: String, val emoji: String?, val ink: String,
    val features: List<SceneLayer>, val eyes: List<SceneLayer>, val mouth: List<SceneLayer>, val accessory: List<SceneLayer>, val transform: String,
)

/** What a scene is painted with. */
sealed interface BotPaint {
    data class Solid(val hex: String) : BotPaint
    /** A radial gradient in the 64 by 64 space: centre (22, 16), radius 50, [from] at the centre and [to] at the rim. */
    data class Radial(val from: String, val to: String) : BotPaint
}

/** A surface a scene is painted on: the screen's canvas, or a recorder in a test. Nothing here can fetch anything: it is given part names and colours only. */
interface BotPainter {
    fun path(part: String, paint: BotPaint, opacity: Float)
    fun emoji(text: String)
    /** [block] is drawn in the face's space: x' = a * x + e, y' = a * y + f (the 64 by 64 space of the parts). */
    fun face(a: Float, e: Float, f: Float, block: () -> Unit)
}

object BotScenes {
    private const val EMOJI_FONT = "Apple Color Emoji,Segoe UI Emoji,Noto Color Emoji,sans-serif"
    private const val STICK = "#3f3a55"
    private const val GOLD = "#f6b81a"
    private const val LEAF_DARK = "#2f9e5b"
    private const val LEAF = "#4cc27a"
    private const val BLUSH = "#ff7a9a"
    private const val TONGUE = "#ff7a93"

    /** The face's transform per background, plain and with room for an accessory (`transforms` of render.go). */
    private val transforms = mapOf(
        "none" to ("" to "matrix(.9 0 0 .9 3.2 6.6)"),
        "soft" to ("matrix(.8 0 0 .8 6.4 6.4)" to "matrix(.72 0 0 .72 8.96 11.68)"),
        "ring" to ("matrix(.78 0 0 .78 7.04 7.04)" to "matrix(.702 0 0 .702 9.536 12.188)"),
    )

    fun of(look: BotLook): BotScene {
        val color = look.fill.color.lowercase()
        val to = look.fill.to.lowercase()
        val gradient = look.fill.type == "gradient"
        val emoji = if (look.kind == "emoji" && look.emoji.isNotEmpty()) look.emoji else null
        val deep = if (gradient) to else color
        val withAcc = emoji == null && look.accessory != "none"
        val (plain, roomy) = transforms[look.background] ?: transforms.getValue("none")
        val background = when (look.background) {
            "soft" -> SceneLayer("bg_soft", deep, ".16")
            "ring" -> SceneLayer("bg_ring", deep, null)
            else -> null
        }
        val ink = BotLooks.ink(BotFill(look.fill.type, color, to))
        val base = BotScene(color, to, gradient, background, look.shape, emoji, ink, emptyList(), emptyList(), emptyList(), emptyList(), if (withAcc) roomy else plain)
        if (emoji != null) return base
        val shine = when (look.shape) { "cloud" -> "shine_cloud"; "hexagon" -> "shine_hex"; else -> "shine_default" }
        val features = buildList {
            add(SceneLayer(shine, "#fff", ".45"))
            if (look.blush) add(SceneLayer("blush", BLUSH, ".5"))
        }
        val eyes = buildList {
            add(SceneLayer("eye_" + look.eyes, null, null))
            if (ink == "#2a2838" && (look.eyes == "dots" || look.eyes == "ovals" || look.eyes == "wink")) add(SceneLayer("eye_" + look.eyes + "_hi", "#fff", null))
        }
        val mouth = if (look.mouth == "none") emptyList() else buildList {
            add(SceneLayer("mouth_" + look.mouth, null, null))
            if (look.mouth == "tongue") add(SceneLayer("mouth_tongue_t", TONGUE, null))
        }
        return base.copy(features = features, eyes = eyes, mouth = mouth, accessory = if (withAcc) accessory(look.accessory, look.accent) else emptyList())
    }

    private fun accessory(kind: String, accent: String): List<SceneLayer> = when (kind) {
        "antenna" -> listOf(SceneLayer("acc_antenna_stick", STICK, null), SceneLayer("acc_antenna_ball", accent, null), SceneLayer("acc_antenna_hi", "#fff", ".6"))
        "headphones" -> listOf(SceneLayer("acc_headphones_band", STICK, null), SceneLayer("acc_headphones_cups", accent, null))
        "bow" -> listOf(SceneLayer("acc_bow", accent, null), SceneLayer("acc_bow_knot", accent, null), SceneLayer("acc_bow_knot", "#000", ".18"))
        "cap" -> listOf(SceneLayer("acc_cap_dome", accent, null), SceneLayer("acc_cap_brim", accent, null), SceneLayer("acc_cap_brim", "#000", ".18"), SceneLayer("acc_cap_button", accent, null))
        "halo" -> listOf(SceneLayer("acc_halo", GOLD, null))
        "sprout" -> listOf(SceneLayer("acc_sprout_stem", LEAF_DARK, null), SceneLayer("acc_sprout_leaves", LEAF, null))
        "crown" -> listOf(SceneLayer("acc_crown", GOLD, null), SceneLayer("acc_crown_gems", accent, null))
        else -> emptyList()
    }

    private val matrix = Regex("""matrix\(([\d.]+) 0 0 [\d.]+ ([\d.]+) ([\d.]+)\)""")

    private fun opacity(layer: SceneLayer) = layer.opacity?.toFloat() ?: 1f

    /** Paints a scene in the order the SVG is written: the background, then the face (the shape, then the emoji, or the shine, blush, eyes, mouth and accessory). */
    fun paint(scene: BotScene, painter: BotPainter) {
        scene.background?.let { painter.path(it.part, BotPaint.Solid(it.fill ?: scene.color), opacity(it)) }
        val body = if (scene.gradient) BotPaint.Radial(scene.color, scene.to) else BotPaint.Solid(scene.color)
        val face = {
            painter.path(scene.body, body, 1f)
            val emoji = scene.emoji
            if (emoji != null) painter.emoji(emoji) else {
                for (l in scene.features) painter.path(l.part, BotPaint.Solid(l.fill ?: scene.ink), opacity(l))
                for (l in scene.eyes) painter.path(l.part, BotPaint.Solid(l.fill ?: scene.ink), opacity(l))
                for (l in scene.mouth) painter.path(l.part, BotPaint.Solid(l.fill ?: scene.ink), opacity(l))
                for (l in scene.accessory) painter.path(l.part, BotPaint.Solid(l.fill ?: scene.ink), opacity(l))
            }
        }
        val m = matrix.matchEntire(scene.transform)
        if (m == null) face() else painter.face(m.groupValues[1].toFloat(), m.groupValues[2].toFloat(), m.groupValues[3].toFloat(), face)
    }
}
