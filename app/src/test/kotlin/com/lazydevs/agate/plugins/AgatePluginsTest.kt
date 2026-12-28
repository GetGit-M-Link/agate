package com.lazydevs.agate.plugins

import io.rebble.libpebblecommon.connection.FakeLibPebble
import io.rebble.libpebblecommon.database.entity.WeatherAppEntry
import io.rebble.libpebblecommon.plugin.SourceShapeNames
import io.rebble.libpebblecommon.weather.WeatherType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.uuid.Uuid

class AgatePluginsTest {
    private fun entry(windMph: Int? = null) = WeatherAppEntry(
        key = Uuid.parse("11111111-2222-3333-4444-555555555555"),
        currentTemp = 21, currentWeatherType = WeatherType.PartlyCloudy.code,
        todayHighTemp = 24, todayLowTemp = 12,
        tomorrowWeatherType = WeatherType.Sun.code, tomorrowHighTemp = 25, tomorrowLowTemp = 13,
        lastUpdateTimeUtcSecs = 0, isCurrentLocation = true, locationName = "Home", forecastShort = "Clouds clearing later",
        todayWindSpeed = windMph,
    )

    private fun text(props: Map<String, Map<String, kotlinx.serialization.json.JsonElement>>, property: String, shape: String = SourceShapeNames.SHORT_TEXT) =
        props.getValue(property).getValue(shape).jsonObject["text"]!!.jsonPrimitive.content

    @Test
    fun `weather serves current conditions in the user's units and leaves out what the forecast lacked`() {
        val props = WeatherPlugin.instance(entry(), "°C", imperial = false).properties
        assertEquals("Home", text(props, "name"))
        assertEquals("21°C", text(props, "temperature"))
        assertEquals("21°C", text(props, "feels_like"), "falls back to the current temperature")
        assertEquals("24°C", text(props, "high"))
        assertEquals("Partly cloudy", text(props, "condition"))
        assertEquals("Clouds clearing later", text(props, "condition", SourceShapeNames.LONG_TEXT))
        assertEquals("partly_cloudy", text(props, "condition_code", SourceShapeNames.LONG_TEXT))
        assertFalse("wind_speed" in props || "humidity" in props || "sunrise" in props)
    }

    @Test
    fun `wind is labelled in the user's unit`() {
        assertEquals("10 mph", text(WeatherPlugin.instance(entry(windMph = 10), "°F", imperial = true).properties, "wind_speed"))
        assertEquals("16 km/h", text(WeatherPlugin.instance(entry(windMph = 10), "°C", imperial = false).properties, "wind_speed"))
    }

    @Test
    fun `units follow the settings`() {
        assertEquals(
            mapOf("locale" to "en-US", "temperature" to "°F", "distance" to "mi", "wind_speed" to "mph", "pressure" to "inHg", "precipitation" to "in", "clock" to "12h"),
            PreferencesPlugin.units(imperial = true, fahrenheit = true, clock24h = false, locale = "en-US"),
        )
        assertEquals("°C", PreferencesPlugin.units(imperial = true, fahrenheit = false, clock24h = true, locale = "en-GB")["temperature"])
    }

    @Test
    fun `complications are the default slots, numbered from zero`() = runTest {
        val plugin = PreferencesPlugin(FakeLibPebble(), flowOf(false))
        val envelope = plugin.observe("preferences", "complications", null, null, null).first()
        assertEquals(listOf("0", "1", "2", "3"), envelope.instances.map { it.instanceId })
        assertEquals("weather", text(envelope.instances[0].properties, "category"))
        assertEquals("battery_level", text(envelope.instances[1].properties, "property"))
        assertEquals(PreferencesPlugin.UUID.toString(), envelope.pluginUuid)
        assertFalse(plugin.serves("weather", "location"))
        assertTrue(WeatherPlugin(FakeLibPebble(), flowOf(false)).serves("weather", "location"))
    }

    @Test
    fun `same uuids as the Core Devices app, so faces find them`() {
        assertEquals("00000000-0000-0000-0001-000000000009", PreferencesPlugin.UUID.toString())
        assertEquals("00000000-0000-0000-0001-000000000002", WeatherPlugin.UUID.toString())
    }
}
