package com.movtery.layer_controller.compat

import com.movtery.layer_controller.data.NormalData
import com.movtery.layer_controller.data.lang.TranslatableString
import com.movtery.layer_controller.event.ClickEvent
import com.movtery.layer_controller.layout.ControlLayout
import com.movtery.layer_controller.pojav.PojavLayoutConverter
import com.movtery.layer_controller.utils.randomUUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Builds the ARVEX default layout from its original PojavLauncher JSON, for this device's screen.
 *
 * The general converter drops two Pojav actions that the default layout uses, restored here:
 * "GUI" (show / hide the other controls) becomes a layer switch, and "Mouse" (virtual mouse)
 * switches the launcher's touch mouse mode.
 */
object ArvexDefaultControls {
    const val EVENT_SWITCH_MOUSE_MODE = "launcher.event.switch_mouse_mode"

    private const val POJAV_TOGGLE_CONTROLS = -2
    private const val POJAV_VIRTUAL_MOUSE = -5

    fun build(json: String, geometry: ControlImportGeometry): ControlLayout {
        val layout = PojavLayoutConverter.importPojav(
            json, geometry.widthPx, geometry.heightPx, geometry.density, "ARVEX Default"
        ).layout
        val codes = Json.parseToJsonElement(json).jsonObject.getValue("mControlDataList").jsonArray.map { button ->
            button.jsonObject.getValue("keycodes").jsonArray.map { it.jsonPrimitive.int }
        }
        val main = layout.layers.first()
        check(main.normalButtons.size == codes.size) { "Converted button count does not match the source layout" }

        val others = mutableListOf<NormalData>()
        val toggles = mutableListOf<NormalData>()
        main.normalButtons.forEachIndexed { index, button ->
            when {
                POJAV_TOGGLE_CONTROLS in codes[index] -> toggles += button.copy(
                    _clickEvents = listOf(ClickEvent(ClickEvent.Type.SwitchLayer, main.uuid))
                )
                POJAV_VIRTUAL_MOUSE in codes[index] -> others += button.copy(
                    _clickEvents = listOf(ClickEvent(ClickEvent.Type.LauncherEvent, EVENT_SWITCH_MOUSE_MODE))
                )
                else -> others += button
            }
        }

        // The toggle sits in its own layer so that hiding the others never hides it
        val toggleLayer = main.copy(name = "ARVEX GUI toggle", uuid = randomUUID(), normalButtons = toggles)
        return layout.copy(
            info = layout.info.copy(
                author = TranslatableString("ARVEX", emptyList()),
                description = TranslatableString("ARVEX default controls", emptyList())
            ),
            layers = listOf(main.copy(name = "ARVEX", normalButtons = others), toggleLayer) + layout.layers.drop(1)
        )
    }
}
