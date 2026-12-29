package org.trailmesh.app.maps

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [28])
class PlaceWeatherTest {
    private val sample = """{"hourly":{"time":[3600,7200],"temperature_2m":[-3,2],
        "precipitation_probability":[20,80],"wind_speed_10m":[12,15],"wind_gusts_10m":[31,48]}}"""

    @Test fun expiredHoursDropOut() {
        assertEquals(2, forecastHours(sample, 7199).size)
        assertEquals(listOf(ForecastHour(7200, 2, 80, 15, 48)), forecastHours(sample, 7200))
        assertTrue(forecastHours(sample, 10800).isEmpty())
    }

    @Test fun rejectsIncompleteAndInvalidForecasts() {
        for (invalid in listOf("{}", sample.replace("80]", "null]"), sample.replace("31,48", "31"),
            sample.replace("7200", "8000"), sample.replace("20,80", "20,130"))) {
            assertTrue(forecastHours(invalid, 3600).isEmpty())
        }
    }
}
