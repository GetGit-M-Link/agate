package com.lazydevs.agate.plugins

import androidx.compose.ui.text.intl.Locale
import io.rebble.libpebblecommon.connection.ConnectedWatchInfo
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.entity.BoolWatchPref
import io.rebble.libpebblecommon.database.entity.WeatherAppEntry
import io.rebble.libpebblecommon.plugin.BooleanShape
import io.rebble.libpebblecommon.plugin.IconPixelSize
import io.rebble.libpebblecommon.plugin.LongTextShape
import io.rebble.libpebblecommon.plugin.NativePlugin
import io.rebble.libpebblecommon.plugin.NumericValueShape
import io.rebble.libpebblecommon.plugin.PluginPermission
import io.rebble.libpebblecommon.plugin.PluginPermissions
import io.rebble.libpebblecommon.plugin.ShortTextShape
import io.rebble.libpebblecommon.plugin.SourceDeclaration
import io.rebble.libpebblecommon.plugin.SourceEnvelope
import io.rebble.libpebblecommon.plugin.SourceInstance
import io.rebble.libpebblecommon.plugin.SourceShapeNames
import io.rebble.libpebblecommon.plugin.TimestampShape
import io.rebble.libpebblecommon.weather.WeatherType
import kotlin.math.roundToInt
import kotlin.uuid.Uuid
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.encodeToJsonElement

/**
 * The two plugins watchfaces such as Gridlock expect the phone app to provide, which live in the
 * Core Devices app rather than in libpebble3. Same uuids, categories and property names as theirs,
 * so a face cannot tell them apart; Agate's versions serve only single values (no hourly or daily
 * series, no drawn icons) and fixed complication slots.
 */
fun registerAgatePlugins(lib: LibPebble, fahrenheit: Flow<Boolean>) {
    lib.registerPlugin(PreferencesPlugin(lib, fahrenheit))
    lib.registerPlugin(WeatherPlugin(lib, fahrenheit))
}

/** Units, the readings shown in complication slots, and the weather locations. */
class PreferencesPlugin(private val lib: LibPebble, private val fahrenheit: Flow<Boolean>) : NativePlugin {
    override val pluginUuid: Uuid = UUID
    override val name = "Preferences"
    override val description = "The user's units and locale, the readings they want in complication slots, and their weather locations."

    override val sources = listOf(
        SourceDeclaration(CATEGORY, listOf(ITEM_UNITS), UNIT_PROPERTIES.associateWith { listOf(SourceShapeNames.SHORT_TEXT) }),
        SourceDeclaration(
            CATEGORY, listOf(ITEM_COMPLICATIONS),
            mapOf(
                "category" to listOf(SourceShapeNames.SHORT_TEXT),
                "item" to listOf(SourceShapeNames.SHORT_TEXT),
                "index" to listOf(SourceShapeNames.NUMERIC_VALUE),
                "property" to listOf(SourceShapeNames.SHORT_TEXT),
            ),
            supportsMultiple = true,
        ),
        SourceDeclaration(
            CATEGORY, listOf(ITEM_WEATHER_LOCATION),
            mapOf(
                SourceInstance.PROPERTY_NAME to listOf(SourceShapeNames.SHORT_TEXT),
                "latitude" to listOf(SourceShapeNames.NUMERIC_VALUE),
                "longitude" to listOf(SourceShapeNames.NUMERIC_VALUE),
                "current" to listOf(SourceShapeNames.BOOLEAN),
            ),
            supportsMultiple = true,
            callerPermissions = listOf(PluginPermission(PluginPermissions.LOCATION)),
        ),
    )

    override fun observe(category: String, item: String, properties: List<String>?, iconPixelSize: IconPixelSize?, limit: Int?): Flow<SourceEnvelope> {
        if (!serves(category, item)) return emptyFlow()
        return when (item) {
            ITEM_UNITS -> combine(lib.healthSettings, lib.watchPrefs, lib.watches, fahrenheit) { health, prefs, watches, f ->
                val clock24h = prefs.firstOrNull { it.pref == BoolWatchPref.Clock24h }?.valueOrDefault() as? Boolean ?: false
                val language = watches.filterIsInstance<ConnectedWatchInfo>().firstOrNull()?.watchInfo?.language
                val locale = language?.takeIf { it.isNotBlank() }?.replace('_', '-') ?: Locale.current.toLanguageTag()
                envelope(listOf(SourceInstance("units", units(health.imperialUnits, f, clock24h, locale).mapValues { text(it.value) })))
            }
            ITEM_COMPLICATIONS -> flowOf(envelope(DEFAULT_COMPLICATIONS.mapIndexed { i, slot -> SourceInstance(i.toString(), slot.properties()) }))
            else -> lib.currentWeather.map { entries -> envelope(entries.map { it.locationInstance() }) }
        }
    }

    private fun envelope(instances: List<SourceInstance>) = SourceEnvelope(pluginUuid.toString(), null, instances)

    private fun WeatherAppEntry.locationInstance() = SourceInstance(
        key.toString(),
        buildMap {
            put(SourceInstance.PROPERTY_NAME, text(locationName))
            latitude?.let { put("latitude", number(NumericValueShape(it))) }
            longitude?.let { put("longitude", number(NumericValueShape(it))) }
            put("current", mapOf(SourceShapeNames.BOOLEAN to encode(BooleanShape(isCurrentLocation))))
        },
    )

    /** One complication slot: instance [index] of `category/item`, showing [property]. */
    data class Slot(val category: String, val item: String, val index: Int, val property: String) {
        fun properties() = mapOf(
            "category" to text(category),
            "item" to text(item),
            "index" to number(NumericValueShape(index.toDouble())),
            "property" to text(property),
        )
    }

    companion object {
        val UUID: Uuid = Uuid.parse("00000000-0000-0000-0001-000000000009")
        const val CATEGORY = "preferences"
        const val ITEM_UNITS = "units"
        const val ITEM_COMPLICATIONS = "complications"
        const val ITEM_WEATHER_LOCATION = "weather_location"
        private val UNIT_PROPERTIES = listOf("locale", "temperature", "distance", "wind_speed", "pressure", "precipitation", "clock")

        /** The Core Devices app's defaults; Agate has no screen to change them yet. */
        val DEFAULT_COMPLICATIONS = listOf(
            Slot("weather", "location", 0, "temperature"),
            Slot("phone", "phone_state", 0, "battery_level"),
            Slot("calendar", "event", 0, "starts_at"),
            Slot("weather", "location", 0, "condition"),
        )

        fun units(imperial: Boolean, fahrenheit: Boolean, clock24h: Boolean, locale: String): Map<String, String> = mapOf(
            "locale" to locale,
            "temperature" to if (fahrenheit) "°F" else "°C",
            "distance" to if (imperial) "mi" else "km",
            "wind_speed" to if (imperial) "mph" else "km/h",
            "pressure" to if (imperial) "inHg" else "hPa",
            "precipitation" to if (imperial) "in" else "mm",
            "clock" to if (clock24h) "24h" else "12h",
        )
    }
}

/** Current conditions for each place in the forecast Agate already sends to the watch's Weather app. */
class WeatherPlugin(private val lib: LibPebble, private val fahrenheit: Flow<Boolean>) : NativePlugin {
    override val pluginUuid: Uuid = UUID
    override val name = "Weather"
    override val description = "Current conditions for the user's weather locations."

    override val sources = listOf(
        SourceDeclaration(
            CATEGORY, listOf(ITEM_LOCATION),
            mapOf(
                SourceInstance.PROPERTY_NAME to listOf(SourceShapeNames.SHORT_TEXT),
                "temperature" to TEMPERATURE,
                "feels_like" to TEMPERATURE,
                "high" to TEMPERATURE,
                "low" to TEMPERATURE,
                "condition" to listOf(SourceShapeNames.SHORT_TEXT, SourceShapeNames.LONG_TEXT),
                "condition_code" to listOf(SourceShapeNames.LONG_TEXT),
                "tomorrow_high" to TEMPERATURE,
                "tomorrow_low" to TEMPERATURE,
                "tomorrow_condition_code" to listOf(SourceShapeNames.LONG_TEXT),
                "precipitation" to listOf(SourceShapeNames.NUMERIC_VALUE, SourceShapeNames.SHORT_TEXT),
                "wind_speed" to listOf(SourceShapeNames.NUMERIC_VALUE, SourceShapeNames.SHORT_TEXT),
                "wind_direction" to listOf(SourceShapeNames.NUMERIC_VALUE),
                "humidity" to listOf(SourceShapeNames.NUMERIC_VALUE, SourceShapeNames.SHORT_TEXT),
                "utc_offset" to listOf(SourceShapeNames.NUMERIC_VALUE),
                "sunrise" to listOf(SourceShapeNames.TIMESTAMP),
                "sunset" to listOf(SourceShapeNames.TIMESTAMP),
            ),
            supportsMultiple = true,
            callerPermissions = listOf(PluginPermission(PluginPermissions.LOCATION)),
            suggestedRefreshIntervalSec = 900,
        ),
    )

    override fun observe(category: String, item: String, properties: List<String>?, iconPixelSize: IconPixelSize?, limit: Int?): Flow<SourceEnvelope> {
        if (!serves(category, item)) return emptyFlow()
        return combine(lib.currentWeather, fahrenheit, lib.healthSettings) { entries, f, health ->
            SourceEnvelope(pluginUuid.toString(), null, entries.map { instance(it, if (f) "°F" else "°C", health.imperialUnits) })
        }
    }

    companion object {
        val UUID: Uuid = Uuid.parse("00000000-0000-0000-0001-000000000002")
        const val CATEGORY = "weather"
        const val ITEM_LOCATION = "location"
        private val TEMPERATURE = listOf(SourceShapeNames.SHORT_TEXT, SourceShapeNames.LONG_TEXT, SourceShapeNames.NUMERIC_VALUE)

        /** Temperatures in [entry] are already in the user's unit; wind arrives in mph. */
        fun instance(entry: WeatherAppEntry, unit: String, imperial: Boolean) = SourceInstance(
            entry.key.toString(),
            buildMap {
                put(SourceInstance.PROPERTY_NAME, text(entry.locationName))
                put("temperature", temperature(entry.currentTemp, unit))
                put("feels_like", temperature(entry.todayFeelsLikeTemp ?: entry.currentTemp, unit))
                put("high", temperature(entry.todayHighTemp, unit))
                put("low", temperature(entry.todayLowTemp, unit))
                put("condition", mapOf(
                    SourceShapeNames.SHORT_TEXT to encode(ShortTextShape(conditionName(entry.currentWeatherType))),
                    SourceShapeNames.LONG_TEXT to encode(LongTextShape(entry.forecastShort)),
                ))
                put("condition_code", mapOf(SourceShapeNames.LONG_TEXT to encode(LongTextShape(conditionCode(entry.currentWeatherType)))))
                put("tomorrow_high", temperature(entry.tomorrowHighTemp, unit))
                put("tomorrow_low", temperature(entry.tomorrowLowTemp, unit))
                put("tomorrow_condition_code", mapOf(SourceShapeNames.LONG_TEXT to encode(LongTextShape(conditionCode(entry.tomorrowWeatherType)))))
                entry.todayPrecipProbability?.let { put("precipitation", percent(it.toDouble())) }
                entry.todayWindSpeed?.let { mph ->
                    val (speed, label) = if (imperial) mph.toDouble() to "mph" else mph * 1.609344 to "km/h"
                    put("wind_speed", mapOf(
                        SourceShapeNames.NUMERIC_VALUE to encode(NumericValueShape(mph.toDouble(), "mph")),
                        SourceShapeNames.SHORT_TEXT to encode(ShortTextShape("${speed.roundToInt()} $label")),
                    ))
                }
                entry.todayWindDirection?.let { put("wind_direction", number(NumericValueShape(it.toDouble(), "°", 0.0, 360.0))) }
                val today = entry.dailyForecast?.firstOrNull()
                today?.humidityPct?.let { put("humidity", percent(it.toDouble())) }
                entry.locationUtcOffsetMin?.let { put("utc_offset", number(NumericValueShape(it.toDouble(), "min"))) }
                today?.sunriseUtcSecs?.let { put("sunrise", mapOf(SourceShapeNames.TIMESTAMP to encode(TimestampShape(it)))) }
                today?.sunsetUtcSecs?.let { put("sunset", mapOf(SourceShapeNames.TIMESTAMP to encode(TimestampShape(it)))) }
            },
        )

        private fun temperature(value: Short, unit: String) = mapOf(
            SourceShapeNames.SHORT_TEXT to encode(ShortTextShape("$value$unit")),
            SourceShapeNames.LONG_TEXT to encode(LongTextShape("$value$unit")),
            SourceShapeNames.NUMERIC_VALUE to encode(NumericValueShape(value.toDouble(), unit)),
        )

        private fun percent(value: Double) = mapOf(
            SourceShapeNames.NUMERIC_VALUE to encode(NumericValueShape(value, "%", 0.0, 100.0)),
            SourceShapeNames.SHORT_TEXT to encode(ShortTextShape("${value.roundToInt()}%")),
        )

        private fun weatherType(code: Byte) = WeatherType.entries.firstOrNull { it.code == code }

        fun conditionName(code: Byte) = when (weatherType(code)) {
            WeatherType.PartlyCloudy -> "Partly cloudy"
            WeatherType.CloudyDay -> "Cloudy"
            WeatherType.LightSnow -> "Light snow"
            WeatherType.LightRain -> "Light rain"
            WeatherType.HeavyRain -> "Heavy rain"
            WeatherType.HeavySnow -> "Heavy snow"
            WeatherType.Sun -> "Sunny"
            WeatherType.RainAndSnow -> "Rain and snow"
            else -> "Unknown"
        }

        /** The fixed vocabulary from the plugin API docs, for faces that draw their own artwork. */
        fun conditionCode(code: Byte) = when (weatherType(code)) {
            WeatherType.PartlyCloudy -> "partly_cloudy"
            WeatherType.CloudyDay -> "cloudy"
            WeatherType.LightSnow -> "light_snow"
            WeatherType.LightRain -> "light_rain"
            WeatherType.HeavyRain -> "heavy_rain"
            WeatherType.HeavySnow -> "heavy_snow"
            WeatherType.Sun -> "sun"
            WeatherType.RainAndSnow -> "rain_and_snow"
            else -> "unknown"
        }
    }
}

private fun text(value: String) = mapOf(SourceShapeNames.SHORT_TEXT to encode(ShortTextShape(value)))

private fun number(value: NumericValueShape) = mapOf(SourceShapeNames.NUMERIC_VALUE to encode(value))

private inline fun <reified T> encode(value: T): JsonElement = Json.encodeToJsonElement(value)
