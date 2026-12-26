package com.jarvis.assistant.live

import com.google.gson.JsonArray
import com.google.gson.JsonObject

/** Builds the 16 Gemini Live functionDeclarations payload. */
object ToolDeclarations {

    fun buildToolsArray(): JsonArray {
        val declarations = JsonArray().apply {
            // Screen tools
            add(fn("inspect_screen", "Read visible interactive and text elements on the current screen.", emptyProps()))
            add(
                fn(
                    "tap",
                    "Tap an element from the latest inspect_screen list by number and exact label.",
                    props {
                        intProp("number", "1-based element number from the latest screen list.")
                        strProp("label", "Exact element label from the latest screen list.")
                        strProp("mode", "Tap mode: click or long_click.", listOf("click", "long_click"))
                        boolProp("user_confirmed", "True only after the user explicitly confirmed a risky action.")
                    },
                    required = listOf("number", "label"),
                )
            )
            add(
                fn(
                    "type_text",
                    "Type text into an input element from the latest inspect_screen list.",
                    props {
                        intProp("number", "1-based element number from the latest screen list.")
                        strProp("label", "Exact element label from the latest screen list.")
                        strProp("text", "Text to type.")
                        boolProp("submit", "Whether to submit/search after typing.")
                        boolProp("clear_first", "Whether to clear existing text before typing.")
                    },
                    required = listOf("number", "label", "text"),
                )
            )
            add(
                fn(
                    "scroll",
                    "Scroll the current screen in a direction.",
                    props {
                        strProp("direction", "Scroll direction.", listOf("up", "down", "left", "right"))
                        strProp("amount", "Scroll amount.", listOf("small", "medium", "large"))
                    },
                    required = listOf("direction"),
                )
            )
            add(
                fn(
                    "press_key",
                    "Press a system navigation key.",
                    props {
                        strProp("key", "System key to press.", listOf("back", "home", "recents", "enter"))
                    },
                    required = listOf("key"),
                )
            )
            add(
                fn(
                    "wait",
                    "Wait briefly for a loading screen and inspect again.",
                    props {
                        intProp("ms", "Milliseconds to wait, between 300 and 3000.")
                    },
                )
            )

            // Direct tools
            add(
                fn(
                    "open_app",
                    "Open an installed app by its display name.",
                    props {
                        strProp("app_name", "App name such as WhatsApp, YouTube, Settings, Spotify.")
                    },
                    required = listOf("app_name"),
                )
            )
            add(
                fn(
                    "open_url",
                    "Open an http or https URL in the browser or target app.",
                    props {
                        strProp("url", "Full http or https URL.")
                    },
                    required = listOf("url"),
                )
            )
            add(
                fn(
                    "web_search",
                    "Search Google or YouTube for a query and open the results.",
                    props {
                        strProp("query", "Search query text.")
                        strProp("engine", "Search engine to open.", listOf("google", "youtube"))
                    },
                    required = listOf("query"),
                )
            )
            add(
                fn(
                    "media_control",
                    "Control active media playback.",
                    props {
                        strProp(
                            "action",
                            "Media action.",
                            listOf("play", "pause", "toggle", "next", "previous", "stop"),
                        )
                    },
                    required = listOf("action"),
                )
            )
            add(
                fn(
                    "set_volume",
                    "Adjust or set device volume.",
                    props {
                        intProp("percent", "Target volume percentage 0 to 100.")
                        strProp("direction", "Relative adjustment.", listOf("up", "down", "mute", "unmute", "max"))
                        strProp("stream", "Audio stream to adjust.", listOf("media", "ring", "alarm", "notification", "call"))
                    },
                )
            )
            add(
                fn(
                    "set_flashlight",
                    "Turn the rear camera flashlight on or off.",
                    props {
                        boolProp("on", "True to turn flashlight on, false for off.")
                    },
                    required = listOf("on"),
                )
            )
            add(
                fn(
                    "set_alarm",
                    "Set an alarm for a 24-hour time.",
                    props {
                        intProp("hour", "Hour 0 to 23.")
                        intProp("minute", "Minute 0 to 59.")
                        strProp("label", "Optional alarm label.")
                    },
                    required = listOf("hour", "minute"),
                )
            )
            add(
                fn(
                    "set_timer",
                    "Start a countdown timer in seconds.",
                    props {
                        intProp("seconds", "Duration in seconds.")
                        strProp("label", "Optional timer label.")
                    },
                    required = listOf("seconds"),
                )
            )
            add(
                fn(
                    "call_contact",
                    "Place a phone call to a saved contact name or phone number.",
                    props {
                        strProp("name", "Contact name or phone number.")
                        boolProp("user_confirmed", "True only after the user confirmed an uncalled number/contact.")
                    },
                    required = listOf("name"),
                )
            )
            add(
                fn(
                    "set_voice",
                    "Switch Jarvis's voice among Aoede, Charon, Kore, Fenrir, Puck, Leda, Orus, Zephyr.",
                    props {
                        strProp(
                            "name",
                            "Voice name.",
                            listOf("Aoede", "Charon", "Kore", "Fenrir", "Puck", "Leda", "Orus", "Zephyr"),
                        )
                    },
                    required = listOf("name"),
                )
            )
            add(
                fn(
                    "task_done",
                    "Mark the multi-step phone task complete with a short summary.",
                    props {
                        strProp("summary", "One-sentence factual summary of what happened.")
                    },
                    required = listOf("summary"),
                )
            )
        }

        return JsonArray().apply {
            add(JsonObject().apply { add("functionDeclarations", declarations) })
        }
    }

    private fun fn(
        name: String,
        description: String,
        properties: JsonObject,
        required: List<String> = emptyList(),
    ): JsonObject {
        val parameters = JsonObject().apply {
            addProperty("type", "object")
            add("properties", properties)
            if (required.isNotEmpty()) {
                add("required", JsonArray().apply { required.forEach(::add) })
            }
        }
        return JsonObject().apply {
            addProperty("name", name)
            addProperty("description", description)
            add("parameters", parameters)
        }
    }

    private fun emptyProps(): JsonObject = JsonObject()

    private class PropBuilder {
        val obj = JsonObject()

        fun strProp(name: String, desc: String, enumValues: List<String>? = null) {
            obj.add(
                name,
                JsonObject().apply {
                    addProperty("type", "string")
                    addProperty("description", desc)
                    if (!enumValues.isNullOrEmpty()) {
                        add("enum", JsonArray().apply { enumValues.forEach(::add) })
                    }
                },
            )
        }

        fun intProp(name: String, desc: String) {
            obj.add(
                name,
                JsonObject().apply {
                    addProperty("type", "integer")
                    addProperty("description", desc)
                },
            )
        }

        fun boolProp(name: String, desc: String) {
            obj.add(
                name,
                JsonObject().apply {
                    addProperty("type", "boolean")
                    addProperty("description", desc)
                },
            )
        }
    }

    private fun props(block: PropBuilder.() -> Unit): JsonObject {
        return PropBuilder().apply(block).obj
    }
}
