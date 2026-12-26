package io.github.devicebridge.android.providers

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.HandlerThread
import io.github.devicebridge.android.app
import io.github.devicebridge.android.deviceResult
import io.github.devicebridge.core.DeviceParam
import io.github.devicebridge.core.DeviceRuntime
import io.github.devicebridge.core.DeviceTool
import io.github.devicebridge.core.DeviceToolSet
import io.github.devicebridge.core.JsonValue
import io.github.devicebridge.core.ToolResult
import io.github.devicebridge.core.jObj
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@DeviceToolSet("sensors")
class SensorTools(private val runtime: DeviceRuntime<*>) {

    private val manager: SensorManager
        get() = runtime.app.getSystemService(Context.SENSOR_SERVICE) as SensorManager

    @DeviceTool(
        name = "list_sensors",
        description = "列出设备上所有传感器及厂商、量程、分辨率。用户问「手机有哪些传感器」时调用。",
        group = "sensors",
    )
    fun listSensors(): ToolResult = deviceResult {
        val list = manager.getSensorList(Sensor.TYPE_ALL)
        ToolResult.ok(jObj {
            "count" to list.size
            "sensors" to JsonValue.Arr(list.map { s ->
                jObj {
                    "name" to s.name
                    "vendor" to s.vendor
                    "type" to s.type
                    "max_range" to s.maximumRange.toDouble()
                    "resolution" to s.resolution.toDouble()
                    "power_ma" to s.power.toDouble()
                    "wake_up" to s.isWakeUpSensor
                }
            })
        })
    }

    @DeviceTool(
        name = "read_sensor_once",
        description = "读取一次指定传感器的实时读数。用户问「现在光线多亮」「手机在动吗」「朝向如何」时调用。",
        group = "sensors",
        timeoutMs = 6_000,
    )
    fun readSensorOnce(
        @DeviceParam(
            name = "sensor_type",
            description = "传感器类型",
            enumValues = ["accelerometer", "gyroscope", "light", "magnetic", "pressure", "proximity", "gravity", "step_counter"],
        ) sensorType: String,
        @DeviceParam(name = "timeout_ms", description = "等待首帧的毫秒数", defaultValue = "1500", optional = true)
        timeoutMs: Long? = 1500,
    ): ToolResult = deviceResult {
        val sensorTypeInt = SENSOR_TYPES[sensorType]
            ?: return@deviceResult ToolResult.fail(io.github.devicebridge.core.ErrorCode.INVALID_ARGUMENTS, "Unknown sensor_type '$sensorType'")
        val sensor = manager.getDefaultSensor(sensorTypeInt)
            ?: return@deviceResult ToolResult.unsupported("Sensor '$sensorType' not present on this device")

        val thread = HandlerThread("dtr-sensor").apply { start() }
        val handler = Handler(thread.looper)
        val latch = CountDownLatch(1)
        val captured = AtomicReference<FloatArray?>(null)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(event: SensorEvent) {
                captured.set(event.values.copyOf())
                latch.countDown()
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
        }
        try {
            manager.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL, handler)
            val got = latch.await((timeoutMs ?: 1500).coerceIn(100, 5_000), TimeUnit.MILLISECONDS)
            val values = captured.get()
            if (!got || values == null) {
                return@deviceResult ToolResult.fail(io.github.devicebridge.core.ErrorCode.TIMEOUT, "No sensor sample within timeout", retryable = true)
            }
            return@deviceResult ToolResult.ok(jObj {
                "sensor_type" to sensorType
                "unit" to (SENSOR_UNITS[sensorType] ?: "raw")
                "values" to JsonValue.Arr(values.map { JsonValue.Num(it) })
                "accuracy" to sensor.resolution.toDouble()
            })
        } finally {
            manager.unregisterListener(listener)
            thread.quitSafely()
        }
    }

    @DeviceTool(
        name = "get_sensor_summary",
        description = "按类别统计传感器数量，快速判断设备是否支持运动/环境感知。",
        group = "sensors",
    )
    fun getSensorSummary(): ToolResult = deviceResult {
        val has = SENSOR_TYPES.mapValues { (_, t) -> manager.getDefaultSensor(t) != null }
        ToolResult.ok(jObj {
            "available" to JsonValue.of(has)
            "available_count" to has.values.count { it }
            "total_declared" to has.size
        })
    }

    private companion object {
        val SENSOR_TYPES = linkedMapOf(
            "accelerometer" to Sensor.TYPE_ACCELEROMETER,
            "gyroscope" to Sensor.TYPE_GYROSCOPE,
            "light" to Sensor.TYPE_LIGHT,
            "magnetic" to Sensor.TYPE_MAGNETIC_FIELD,
            "pressure" to Sensor.TYPE_PRESSURE,
            "proximity" to Sensor.TYPE_PROXIMITY,
            "gravity" to Sensor.TYPE_GRAVITY,
            "step_counter" to Sensor.TYPE_STEP_COUNTER,
        )
        val SENSOR_UNITS = mapOf(
            "accelerometer" to "m/s^2",
            "gyroscope" to "rad/s",
            "light" to "lx",
            "magnetic" to "uT",
            "pressure" to "hPa",
            "proximity" to "cm",
            "gravity" to "m/s^2",
            "step_counter" to "steps",
        )
    }
}
