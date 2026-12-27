package app.glow

import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll

/**
 * What a tap outside the app asks for. [lamp] is the address of any lamp in the room, which unlike
 * the room's name never changes; null means the whole home.
 */
sealed interface LampCommand {
    val lamp: String?

    data class Toggle(override val lamp: String?) : LampCommand
    data class Dim(override val lamp: String?, val by: Int) : LampCommand
    data class Set(override val lamp: String?, val change: LampChange) : LampCommand
    /** A dragged slider. Its value comes separately, see [withValue]. */
    data class Slide(override val lamp: String?, val warmth: Boolean) : LampCommand {
        fun withValue(text: String?): LampCommand? = text?.trim()?.toFloatOrNull()?.roundToInt()?.let {
            Set(lamp, if (warmth) LampChange(power = true, cct = it) else LampChange(brightness = it))
        }
    }

    data class Apply(override val lamp: String?, val scene: Long) : LampCommand

    /** As an intent action, which also keeps Android from merging the pending intents of two buttons. */
    fun encode(): String = when (this) {
        is Toggle -> listOf("toggle", lamp)
        is Dim -> listOf("dim", lamp, by)
        is Set -> listOf("set", lamp, change.power, change.brightness, change.cct)
        is Slide -> listOf("slide", lamp, warmth)
        is Apply -> listOf("apply", lamp, scene)
    }.joinToString("|") { it?.toString().orEmpty() }

    companion object {
        /** Null for anything [encode] did not write. */
        fun decode(text: String?): LampCommand? {
            val parts = text.orEmpty().split("|")
            val lamp = parts.getOrNull(1)?.ifEmpty { null }
            return when {
                parts[0] == "toggle" && parts.size == 2 -> Toggle(lamp)
                parts[0] == "dim" && parts.size == 3 -> parts[2].toIntOrNull()?.let { Dim(lamp, it) }
                parts[0] == "set" && parts.size == 5 ->
                    Set(lamp, LampChange(parts[2].toBooleanStrictOrNull(), parts[3].toIntOrNull(), parts[4].toIntOrNull()))
                parts[0] == "slide" && parts.size == 3 -> parts[2].toBooleanStrictOrNull()?.let { Slide(lamp, it) }
                parts[0] == "apply" && parts.size == 3 -> parts[2].toLongOrNull()?.let { Apply(lamp, it) }
                else -> null
            }
        }
    }
}

class LampCommands @Inject constructor(private val repository: LampRepository, private val scenes: Scenes) {
    /** Returns when the lamps have confirmed or failed. */
    suspend fun run(command: LampCommand) {
        val rooms = repository.lamps.first().toRooms()
        val targets = if (command.lamp == null) rooms else rooms.filter { it.has(command.lamp) }
        val scene = if (command is LampCommand.Apply) scenes.all.first().find { it.id == command.scene } else null
        val switchOn = if (command.lamp == null) !targets.anyOn() else targets.none { it.on }
        targets.flatMap { room ->
            val change = when (command) {
                is LampCommand.Toggle -> LampChange(power = switchOn)
                is LampCommand.Dim -> room.dimmed(command.by)
                is LampCommand.Set -> command.change
                is LampCommand.Slide -> return // Has no value yet.
                is LampCommand.Apply -> scene?.change ?: return
            }
            room.lamps.map { repository.set(it.address, change) }
        }.joinAll()
    }

    /** Stops at 1 %, so that dimming never switches off by accident. */
    private fun LampRoom.dimmed(by: Int): LampChange {
        val level = state?.level ?: return LampChange()
        return if (level == 0 && by < 0) LampChange() else LampChange(brightness = (level + by).coerceIn(1, 100))
    }
}

fun LampRoom.has(address: String?) = lamps.any { it.address == address }
