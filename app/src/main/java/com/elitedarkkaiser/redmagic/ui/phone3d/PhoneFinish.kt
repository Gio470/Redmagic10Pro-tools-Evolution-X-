package com.elitedarkkaiser.redmagic.ui.phone3d

/**
 * The finishes the RedMagic 10 Pro came in, for the 3D model to wear. What each looks like is in
 * the model file, under [id]; the first is what the model wears until another is chosen.
 */
enum class PhoneFinish(val id: String, val label: String) {
    LIGHTSPEED("lightspeed", "Lightspeed"),
    SHADOW("shadow", "Shadow"),
    MOONLIGHT("moonlight", "Moonlight"),
    DUSK("dusk", "Dusk"),
    GOLDEN_SAGA("golden", "Golden Saga");

    companion object {
        fun of(id: String?) = entries.firstOrNull { it.id == id } ?: LIGHTSPEED
    }
}
