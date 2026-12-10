package ir.example.hooma.domain.model

/** Deterministic wiring and motion-trigger behavior for the home document. */
object SmartHomeCircuit {
    fun connect(document: HomeDocument, switchId: String, lightIds: List<String>): HomeDocument? {
        val control = document.devices.firstOrNull { it.id == switchId && it.type.equals("switch", ignoreCase = true) }
            ?: return null
        val validLightIds = document.devices.asSequence().filter { isLight(it.type) }.map { it.id }.toSet()
        val accepted = lightIds.filter { it in validLightIds && it != switchId }.distinct()
        return document.copy(
            devices = document.devices.map { device ->
                when {
                    device.id == switchId -> device.copy(linkedDeviceIds = accepted)
                    device.id in accepted -> device.copy(isOn = control.isOn)
                    else -> device
                }
            }, updatedAt = System.currentTimeMillis()
        )
    }

    /** Attach a motion sensor to one or more switches. */
    fun connectSensor(document: HomeDocument, sensorId: String, switchIds: List<String>): HomeDocument? {
        val sensor = document.devices.firstOrNull {
            it.id == sensorId && (it.type.equals("motion_sensor", true) || it.type.equals("sensor", true))
        } ?: return null
        val validSwitchIds = document.devices.filter { it.type.equals("switch", true) }.map { it.id }.toSet()
        val accepted = switchIds.filter { it in validSwitchIds && it != sensor.id }.distinct()
        return document.copy(
            devices = document.devices.map { if (it.id == sensorId) it.copy(linkedSwitchIds = accepted) else it },
            updatedAt = System.currentTimeMillis()
        )
    }

    /** Motion is an ON trigger: activate linked switches and their linked lights. */
    fun triggerMotion(document: HomeDocument, sensorId: String): HomeDocument? {
        val sensor = document.devices.firstOrNull {
            it.id == sensorId && (it.type.equals("motion_sensor", true) || it.type.equals("sensor", true))
        } ?: return null
        val switchIds = sensor.linkedSwitchIds.toSet()
        if (switchIds.isEmpty()) return document
        val lightIds = document.devices.filter { it.id in switchIds }.flatMap { it.linkedDeviceIds }.toSet()
        val affected = switchIds + lightIds
        return document.copy(
            devices = document.devices.map { if (it.id in affected) it.copy(isOn = true) else it },
            updatedAt = System.currentTimeMillis()
        )
    }

    fun toggle(document: HomeDocument, deviceId: String): HomeDocument? {
        val device = document.devices.firstOrNull { it.id == deviceId } ?: return null
        val targetState = !device.isOn
        val affectedIds = if (device.type.equals("switch", ignoreCase = true)) device.linkedDeviceIds.toSet() + device.id else setOf(device.id)
        return document.copy(
            devices = document.devices.map { current ->
                if (current.id in affectedIds && (current.id == device.id || isLight(current.type))) current.copy(isOn = targetState) else current
            }, updatedAt = System.currentTimeMillis()
        )
    }

    fun isLight(type: String): Boolean = type.equals("ceiling_light", true) || type.equals("light", true) || type.equals("lamp", true)
}
