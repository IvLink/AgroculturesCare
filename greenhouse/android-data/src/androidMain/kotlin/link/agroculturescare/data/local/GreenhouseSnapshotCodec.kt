package link.agroculturescare.data.local

import link.agroculturescare.greenhouse.model.*
import org.json.JSONArray
import org.json.JSONObject
import kotlin.time.Instant

internal object GreenhouseSnapshotCodec {
    fun encode(snapshot: GreenhouseSnapshot): String = JSONObject().apply {
        put("version", 1)
        put("origin", snapshot.measurementOrigin.name)
        nullable("zone_id", snapshot.zoneId)
        nullable("zone_name", snapshot.zoneName)
        nullable("device_id", snapshot.deviceId)
        nullable("device_name", snapshot.deviceName)
        put("readings", JSONArray().apply {
            snapshot.readings.forEach { reading -> put(JSONObject().apply {
                put("metric", reading.metric.name)
                nullable("value", reading.value)
                nullable("measured_at", reading.measuredAt?.toString())
                put("status", reading.status.name)
                nullable("sensor_id", reading.sensorId)
                nullable("device_id", reading.deviceId)
                nullable("zone_id", reading.zoneId)
            }) }
        })
        put("history", JSONArray().apply {
            snapshot.history.forEach { point -> put(JSONObject().apply {
                put("metric", point.metric.name)
                put("measured_at", point.measuredAt.toString())
                nullable("value", point.value)
            }) }
        })
    }.toString()

    fun decode(payload: String): GreenhouseSnapshot {
        val root = JSONObject(payload)
        require(root.getInt("version") == 1)
        val readings = root.getJSONArray("readings").objects().map { item ->
            SensorReading(GreenhouseMetric.valueOf(item.getString("metric")), item.number("value"),
                item.text("measured_at")?.let(Instant::parse), SensorStatus.valueOf(item.getString("status")),
                item.text("sensor_id"), item.text("device_id"), item.text("zone_id"))
        }
        require(readings.size == GreenhouseMetric.entries.size && readings.map { it.metric }.toSet() == GreenhouseMetric.entries.toSet())
        require(readings.all { reading ->
            when (reading.status) {
                SensorStatus.CURRENT, SensorStatus.STALE -> reading.value != null && reading.measuredAt != null
                SensorStatus.NOT_INSTALLED -> reading.value == null && reading.measuredAt == null
                SensorStatus.ERROR -> reading.value == null
            }
        })
        return GreenhouseSnapshot(readings = readings,
            history = root.getJSONArray("history").objects().map { item ->
                GreenhouseSample(GreenhouseMetric.valueOf(item.getString("metric")),
                    Instant.parse(item.getString("measured_at")), item.number("value"))
            }, weather = null, measurementOrigin = MeasurementOrigin.valueOf(root.getString("origin")),
            zoneId = root.text("zone_id"), zoneName = root.text("zone_name"),
            deviceId = root.text("device_id"), deviceName = root.text("device_name"))
    }

    private fun JSONObject.nullable(key: String, value: Any?) { put(key, value ?: JSONObject.NULL) }
    private fun JSONObject.text(key: String): String? = if (get(key) == JSONObject.NULL) null else getString(key)
    private fun JSONObject.number(key: String): Double? = if (get(key) == JSONObject.NULL) null else getDouble(key).also { require(it.isFinite()) }
    private fun JSONArray.objects() = (0 until length()).map(::getJSONObject)
}
