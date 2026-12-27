package app.glow

import android.app.PendingIntent
import android.service.controls.Control
import android.service.controls.ControlsProviderService
import android.service.controls.DeviceTypes
import android.service.controls.actions.BooleanAction
import android.service.controls.actions.ControlAction
import android.service.controls.actions.FloatAction
import android.service.controls.templates.ControlButton
import android.service.controls.templates.RangeTemplate
import android.service.controls.templates.ToggleRangeTemplate
import dagger.hilt.android.AndroidEntryPoint
import java.util.concurrent.Flow
import java.util.function.Consumer
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.jdk9.asPublisher

/** Android's device controls: per room a light with draggable brightness, and its colour temperature. */
@AndroidEntryPoint
class LampControlsService : ControlsProviderService() {
    @Inject lateinit var repository: LampRepository

    override fun createPublisherForAllAvailable(): Flow.Publisher<Control> = flow {
        repository.lamps.first().toRooms().forEach { room -> KINDS.forEach { emit(control(it, room, live = false)) } }
    }.asPublisher()

    override fun createPublisherFor(controlIds: List<String>): Flow.Publisher<Control> = repository.lamps
        .onStart { controlIds.map(::address).distinct().forEach(repository::refresh) }
        .transform { lamps ->
            val rooms = lamps.toRooms()
            controlIds.forEach { id ->
                val room = rooms.find { it.has(address(id)) }
                emit(if (room == null) missing(id) else control(id.substringBefore(':'), room, live = true, id))
            }
        }.asPublisher()

    override fun performControlAction(controlId: String, action: ControlAction, consumer: Consumer<Int>) {
        val change = when (action) {
            is BooleanAction -> LampChange(power = action.newState)
            is FloatAction -> {
                val value = action.newValue.roundToInt()
                if (controlId.startsWith(WARMTH)) LampChange(cct = value) else LampChange(brightness = value)
            }
            else -> return consumer.accept(ControlAction.RESPONSE_FAIL)
        }
        consumer.accept(ControlAction.RESPONSE_OK) // Accepted; the control itself shows how it went.
        val lamps = repository.latestLamps.value.orEmpty().toRooms().find { it.has(address(controlId)) }?.lamps
        (lamps?.map { it.address } ?: listOf(address(controlId))).forEach { repository.set(it, change) }
    }

    private fun address(id: String) = id.substringAfter(':')

    private fun control(
        kind: String, room: LampRoom, live: Boolean, id: String = "$kind:${room.lamps.first().address}",
    ): Control {
        val warmth = kind == WARMTH
        val open = RoomActivity.stack(this, room.name)
            .getPendingIntent(0, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val builder = Control.StatefulBuilder(id, open!!)
            .setTitle(if (warmth) "${room.name} colour" else room.name)
            .setSubtitle(if (warmth) "Warm to cool" else "Brightness")
            .setStructure("Glow")
            .setDeviceType(DeviceTypes.TYPE_LIGHT)
        val state = room.state
        if (!live || state == null) return builder.setStatus(Control.STATUS_UNKNOWN).build()
        val template = if (warmth) {
            val range = LampProtocol.CCT_RANGE
            RangeTemplate(id, range.first.toFloat(), range.last.toFloat(), state.cct.toFloat(), 100f, "%.0f K")
        } else {
            ToggleRangeTemplate(
                id, ControlButton(room.on, if (room.on) "Turn off" else "Turn on"),
                RangeTemplate(id, 0f, 100f, state.level.toFloat(), 1f, "%.0f %%"),
            )
        }
        return builder.setStatus(Control.STATUS_OK).setControlTemplate(template)
            .setStatusText(if (room.pending || room.error != null) room.shortStatus() else if (room.on) "On" else "Off")
            .build()
    }

    private fun missing(id: String): Control {
        val open = PendingIntent.getActivity(
            this, 0, android.content.Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        return Control.StatefulBuilder(id, open).setTitle("Removed lamp").setStatus(Control.STATUS_NOT_FOUND).build()
    }

    private companion object {
        const val LIGHT = "light"
        const val WARMTH = "warmth"
        val KINDS = listOf(LIGHT, WARMTH)
    }
}
