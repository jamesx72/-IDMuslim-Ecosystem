package com.example.utils

import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.display.DisplayManager
import android.view.Display
import android.view.Surface
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class QiblaCompassManager(private val context: Context) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val displayManager = context.getSystemService(DisplayManager::class.java)
    private val accelerometer = sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    private val magnetometer = sensorManager?.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
    private val rotationSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    private val gravity = FloatArray(3)
    private val geomagnetic = FloatArray(3)
    private var hasGravityReading = false
    private var hasMagneticReading = false

    private val rotationMatrix = FloatArray(9)
    private val remappedRotationMatrix = FloatArray(9)
    private val orientation = FloatArray(3)

    private val _azimuth = MutableStateFlow(0f)
    val azimuth: StateFlow<Float> = _azimuth.asStateFlow()

    private val _accuracy = MutableStateFlow(SensorManager.SENSOR_STATUS_ACCURACY_HIGH)
    val accuracy: StateFlow<Int> = _accuracy.asStateFlow()

    private val _isSensorAvailable = MutableStateFlow(true)
    val isSensorAvailable: StateFlow<Boolean> = _isSensorAvailable.asStateFlow()

    private val _declinationDegrees = MutableStateFlow(0f)
    val declinationDegrees: StateFlow<Float> = _declinationDegrees.asStateFlow()

    private var isListening = false
    private var hasInitialAzimuth = false

    companion object {
        // Kaaba, Mecca coordinates
        const val MECCA_LATITUDE = PrayerTimesCalculator.MECCA_LATITUDE
        const val MECCA_LONGITUDE = PrayerTimesCalculator.MECCA_LONGITUDE

        /**
         * Calculates Qibla Bearing (in degrees from true north 0..360) using Adhan's astronomical formula.
         */
        fun calculateQiblaBearing(userLat: Double, userLng: Double): Float {
            return PrayerTimesCalculator.calculateQiblaBearing(userLat, userLng)
        }

        /**
         * Calculates distance in kilometers between user and Kaaba using Haversine formula.
         */
        fun calculateDistanceToKaabaKm(userLat: Double, userLng: Double): Double {
            return PrayerTimesCalculator.calculateDistanceToKaabaKm(userLat, userLng)
        }
    }

    /**
     * Updates the World Magnetic Model declination correction so azimuth points to True North
     * matching the astronomical Qibla bearing.
     */
    fun updateLocation(latitude: Double, longitude: Double, altitudeMeters: Float = 0f) {
        val field = GeomagneticField(
            latitude.toFloat(),
            longitude.toFloat(),
            altitudeMeters,
            System.currentTimeMillis()
        )
        _declinationDegrees.value = field.declination
    }

    fun startListening() {
        if (isListening) return
        val hasAccel = accelerometer != null
        val hasMag = magnetometer != null
        val hasRot = rotationSensor != null

        if (!hasRot && (!hasAccel || !hasMag)) {
            _isSensorAvailable.value = false
            return
        }

        _isSensorAvailable.value = true
        if (hasRot) {
            sensorManager?.registerListener(this, rotationSensor, SensorManager.SENSOR_DELAY_UI)
        } else {
            sensorManager?.registerListener(this, accelerometer, SensorManager.SENSOR_DELAY_UI)
            sensorManager?.registerListener(this, magnetometer, SensorManager.SENSOR_DELAY_UI)
        }
        isListening = true
    }

    fun stopListening() {
        if (!isListening) return
        sensorManager?.unregisterListener(this)
        isListening = false
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null) return

        when (event.sensor.type) {
            Sensor.TYPE_ROTATION_VECTOR -> {
                SensorManager.getRotationMatrixFromVector(rotationMatrix, event.values)
                updateAzimuthFromMatrix(rotationMatrix)
            }

            Sensor.TYPE_ACCELEROMETER -> {
                val alpha = 0.8f
                if (!hasGravityReading) {
                    System.arraycopy(event.values, 0, gravity, 0, 3)
                    hasGravityReading = true
                } else {
                    gravity[0] = alpha * gravity[0] + (1f - alpha) * event.values[0]
                    gravity[1] = alpha * gravity[1] + (1f - alpha) * event.values[1]
                    gravity[2] = alpha * gravity[2] + (1f - alpha) * event.values[2]
                }
                if (hasMagneticReading) {
                    computeFallbackRotation()
                }
            }

            Sensor.TYPE_MAGNETIC_FIELD -> {
                val alpha = 0.8f
                if (!hasMagneticReading) {
                    System.arraycopy(event.values, 0, geomagnetic, 0, 3)
                    hasMagneticReading = true
                } else {
                    geomagnetic[0] = alpha * geomagnetic[0] + (1f - alpha) * event.values[0]
                    geomagnetic[1] = alpha * geomagnetic[1] + (1f - alpha) * event.values[1]
                    geomagnetic[2] = alpha * geomagnetic[2] + (1f - alpha) * event.values[2]
                }
                if (hasGravityReading) {
                    computeFallbackRotation()
                }
            }
        }
    }

    private fun computeFallbackRotation() {
        val success = SensorManager.getRotationMatrix(rotationMatrix, null, gravity, geomagnetic)
        if (success) {
            updateAzimuthFromMatrix(rotationMatrix)
        }
    }

    private fun updateAzimuthFromMatrix(matrix: FloatArray) {
        val displayRotation = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.rotation ?: Surface.ROTATION_0
        val (axisX, axisY) = when (displayRotation) {
            Surface.ROTATION_90 -> SensorManager.AXIS_Y to SensorManager.AXIS_MINUS_X
            Surface.ROTATION_180 -> SensorManager.AXIS_MINUS_X to SensorManager.AXIS_MINUS_Y
            Surface.ROTATION_270 -> SensorManager.AXIS_MINUS_Y to SensorManager.AXIS_X
            else -> SensorManager.AXIS_X to SensorManager.AXIS_Y
        }

        val matrixToUse = if (displayRotation == Surface.ROTATION_0) {
            matrix
        } else {
            SensorManager.remapCoordinateSystem(matrix, axisX, axisY, remappedRotationMatrix)
            remappedRotationMatrix
        }

        SensorManager.getOrientation(matrixToUse, orientation)
        var azimuthDeg = Math.toDegrees(orientation[0].toDouble()).toFloat()
        // Convert magnetic north heading to True North heading using WMM declination
        azimuthDeg += _declinationDegrees.value
        azimuthDeg = ((azimuthDeg % 360f) + 360f) % 360f

        _azimuth.value = if (!hasInitialAzimuth) {
            hasInitialAzimuth = true
            azimuthDeg
        } else {
            smoothAzimuth(_azimuth.value, azimuthDeg)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
        if (sensor?.type == Sensor.TYPE_MAGNETIC_FIELD || sensor?.type == Sensor.TYPE_ROTATION_VECTOR) {
            _accuracy.value = accuracy
        }
    }

    private fun smoothAzimuth(oldAzimuth: Float, newAzimuth: Float): Float {
        var diff = newAzimuth - oldAzimuth
        while (diff < -180f) diff += 360f
        while (diff > 180f) diff -= 360f
        return ((oldAzimuth + 0.22f * diff) % 360f + 360f) % 360f
    }
}
