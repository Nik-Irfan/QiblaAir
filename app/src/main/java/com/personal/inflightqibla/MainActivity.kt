package com.personal.inflightqibla

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Bundle
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.batoulapps.adhan.*
import com.batoulapps.adhan.data.DateComponents
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.*

// OLED Aviation Palette
val OledBlack = Color(0xFF050507)
val CardSurface = Color(0xFF111319)
val CardBorder = Color(0xFF1F2430)
val WarmGold = Color(0xFFE5B95C)
val EmeraldLive = Color(0xFF34D399)
val AmberEst = Color(0xFFFBBF24)
val TextPrimary = Color(0xFFF3F4F6)
val TextMuted = Color(0xFF9CA3AF)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = OledBlack,
                    surface = CardSurface,
                    primary = WarmGold
                )
            ) {
                InflightQiblaApp()
            }
        }
    }
}

data class FlightPreset(
    val code: String,
    val label: String,
    val depLat: Double,
    val depLon: Double,
    val arrLat: Double,
    val arrLon: Double,
    val durationHours: Double,
    val defaultHeading: Float
)

data class SeatAnalysis(
    val seatCode: String,
    val type: String, // WINDOW, MIDDLE, AISLE
    val side: String, // LEFT, RIGHT, CENTER
    val gpsAdvice: String,
    val isWindow: Boolean
)

data class WaypointPrayer(
    val name: String,
    val timeMyt: String,
    val timeJst: String,
    val qiblaTrueDeg: Float,
    val qiblaRelativeToNoseDeg: Float,
    val flightProgressPct: Int,
    val isInFlight: Boolean
)

val FlightPresets = listOf(
    FlightPreset("KUL-NRT", "KLIA (KUL) → Narita (NRT)", 2.7456, 101.7072, 35.7720, 140.3929, 7.0, 48f),
    FlightPreset("KUL-HND", "KLIA (KUL) → Haneda (HND)", 2.7456, 101.7072, 35.5494, 139.7798, 7.0, 48f),
    FlightPreset("KUL-KIX", "KLIA (KUL) → Osaka (KIX)", 2.7456, 101.7072, 34.4320, 135.2304, 6.5, 46f)
)

fun analyzeSeat(rawSeat: String): SeatAnalysis {
    val clean = rawSeat.trim().uppercase()
    val letter = clean.lastOrNull { it.isLetter() }
    return when (letter) {
        'A' -> SeatAnalysis(clean, "Left Window", "LEFT", "Window seat! Hold phone flat against glass for 30s to sync GPS.", true)
        'K', 'F' -> SeatAnalysis(clean, "Right Window", "RIGHT", "Window seat! Hold phone flat against glass for 30s to sync GPS.", true)
        'B', 'E', 'H', 'J' -> SeatAnalysis(clean, "Middle Seat", "CENTER", "Middle seat: GPS may struggle. Borrow window glass for 30s; Dead Reckoning holds lock after.", false)
        'C', 'D', 'G' -> SeatAnalysis(clean, "Aisle Seat", "CENTER", "Aisle seat: Step to an exit/galley window for 30s to lock GPS, then return to seat.", false)
        else -> SeatAnalysis(clean.ifEmpty { "—" }, "Enter Seat (e.g. 24A)", "CENTER", "Add your seat number to get window-lock & cabin orientation tips.", false)
    }
}

fun calculateGreatCirclePoint(lat1: Double, lon1: Double, lat2: Double, lon2: Double, f: Double): Pair<Double, Double> {
    val phi1 = Math.toRadians(lat1)
    val lam1 = Math.toRadians(lon1)
    val phi2 = Math.toRadians(lat2)
    val lam2 = Math.toRadians(lon2)
    val d = 2 * asin(sqrt(sin((phi2 - phi1) / 2).pow(2) + cos(phi1) * cos(phi2) * sin((lam2 - lam1) / 2).pow(2)))
    if (d == 0.0) return Pair(lat1, lon1)
    val a = sin((1 - f) * d) / sin(d)
    val b = sin(f * d) / sin(d)
    val x = a * cos(phi1) * cos(lam1) + b * cos(phi2) * cos(lam2)
    val y = a * cos(phi1) * sin(lam1) + b * cos(phi2) * sin(lam2)
    val z = a * sin(phi1) + b * sin(phi2)
    val phi3 = atan2(z, sqrt(x * x + y * y))
    val lam3 = atan2(y, x)
    return Pair(Math.toDegrees(phi3), Math.toDegrees(lam3))
}

fun calculateBearing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
    val phi1 = Math.toRadians(lat1)
    val phi2 = Math.toRadians(lat2)
    val dLam = Math.toRadians(lon2 - lon1)
    val y = sin(dLam) * cos(phi2)
    val x = cos(phi1) * sin(phi2) - sin(phi1) * cos(phi2) * cos(dLam)
    return ((Math.toDegrees(atan2(y, x)) + 360.0) % 360.0).toFloat()
}

fun buildFlightPrayerSchedule(preset: FlightPreset, depHourMyt: Int, depMinMyt: Int): List<WaypointPrayer> {
    val calMyt = Calendar.getInstance(TimeZone.getTimeZone("Asia/Kuala_Lumpur")).apply {
        set(Calendar.HOUR_OF_DAY, depHourMyt)
        set(Calendar.MINUTE, depMinMyt)
        set(Calendar.SECOND, 0)
    }
    val depMillis = calMyt.timeInMillis
    val durationMillis = (preset.durationHours * 3600_000).toLong()
    val arrMillis = depMillis + durationMillis

    val params = CalculationMethod.SINGAPORE.parameters.copy(madhab = Madhab.SHAFI)
    val fmtMyt = SimpleDateFormat("hh:mm a", Locale.US).apply { timeZone = TimeZone.getTimeZone("Asia/Kuala_Lumpur") }
    val fmtJst = SimpleDateFormat("hh:mm a", Locale.US).apply { timeZone = TimeZone.getTimeZone("Asia/Tokyo") }

    // Sample points along the flight + arrival to find exact in-flight prayer crossings
    val prayerNames = listOf("Subuh (Fajr)", "Syuruk (Sunrise)", "Zohor", "Asar", "Maghrib", "Isyak")
    val results = mutableListOf<WaypointPrayer>()

    for (pIndex in prayerNames.indices) {
        var matchedTime: Long? = null
        var matchedProgress = 0
        var matchedLat = preset.depLat
        var matchedLon = preset.depLon

        // Scan 140 steps (~3 min intervals) across the flight
        for (step in 0..140) {
            val f = step / 140.0
            val tMillis = depMillis + (f * durationMillis).toLong()
            val (lat, lon) = calculateGreatCirclePoint(preset.depLat, preset.depLon, preset.arrLat, preset.arrLon, f)
            val stepCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = tMillis }
            val dc = DateComponents.from(stepCal.time)
            val pt = PrayerTimes(Coordinates(lat, lon), dc, params)

            val pDate = when (pIndex) {
                0 -> pt.fajr
                1 -> pt.sunrise
                2 -> pt.dhuhr
                3 -> pt.asr
                4 -> pt.maghrib
                else -> pt.isha
            }
            if (pDate != null && kotlin.math.abs(pDate.time - tMillis) < 180_000) {
                matchedTime = pDate.time
                matchedProgress = (f * 100).toInt()
                matchedLat = lat
                matchedLon = lon
                break
            }
        }

        // If prayer occurs after landing, calculate at destination airport
        if (matchedTime == null) {
            val arrCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = arrMillis }
            val ptArr = PrayerTimes(Coordinates(preset.arrLat, preset.arrLon), DateComponents.from(arrCal.time), params)
            val pDate = when (pIndex) {
                0 -> ptArr.fajr
                1 -> ptArr.sunrise
                2 -> ptArr.dhuhr
                3 -> ptArr.asr
                4 -> ptArr.maghrib
                else -> ptArr.isha
            }
            if (pDate != null) {
                matchedTime = pDate.time
                matchedProgress = 100
                matchedLat = preset.arrLat
                matchedLon = preset.arrLon
            }
        }

        if (matchedTime != null) {
            val qTrue = Qibla(Coordinates(matchedLat, matchedLon)).direction.toFloat()
            val nextPt = calculateGreatCirclePoint(
                preset.depLat, preset.depLon, preset.arrLat, preset.arrLon,
                min(1.0, (matchedProgress / 100.0) + 0.05)
            )
            val heading = if (matchedProgress < 98) {
                calculateBearing(matchedLat, matchedLon, nextPt.first, nextPt.second)
            } else {
                preset.defaultHeading
            }
            val relNose = ((qTrue - heading + 360f) % 360f)
            val inFlight = matchedTime in depMillis..arrMillis
Use code with caution.
results.add(
WaypointPrayer(
name = prayerNames[pIndex],
timeMyt = fmtMyt.format(Date(matchedTime)),
timeJst = fmtJst.format(Date(matchedTime)),
qiblaTrueDeg = qTrue,
qiblaRelativeToNoseDeg = relNose,
flightProgressPct = matchedProgress,
isInFlight = inFlight
)
)
}
}
return results
}
fun relativeDirectionText(deg: Float): String {
val d = (deg + 360f) % 360f
return when {
d < 22.5 || d >= 337.5 -> "Straight Ahead (Cockpit)"
d < 67.5 -> "Front-Right"
d < 112.5 -> "Right Wing (90°)"
d < 157.5 -> "Rear-Right"
d < 202.5 -> "Behind You (Tail)"
d < 247.5 -> "Rear-Left (Toward Left Window)"
d < 292.5 -> "Left Wing (270°)"
else -> "Front-Left"
}
}
@SuppressLint("MissingPermission")
@Composable
fun InflightQiblaApp() {
val context = LocalContext.current
var selectedTab by remember { mutableIntStateOf(0) } // 0 = Flight & Seat, 1 = Live HUD & AR
// Flight & Seat State
var flightNumber by remember { mutableStateOf("MH88") }
var seatNumber by remember { mutableStateOf("24A") }
var selectedPreset by remember { mutableStateOf(FlightPresets[0]) }
var depHour by remember { mutableIntStateOf(0) } // 12:00 AM
var depMin by remember { mutableIntStateOf(0) }
val seatInfo = remember(seatNumber) { analyzeSeat(seatNumber) }
val schedule = remember(selectedPreset, depHour, depMin) {
buildFlightPrayerSchedule(selectedPreset, depHour, depMin)
}
// Live GPS & Dead Reckoning State
var hasPermissions by remember {
mutableStateOf(
ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
)
}
val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { perms ->
hasPermissions = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true
}
var currentLat by remember { mutableDoubleStateOf(selectedPreset.depLat) }
var currentLon by remember { mutableDoubleStateOf(selectedPreset.depLon) }
var currentBearing by remember { mutableFloatStateOf(selectedPreset.defaultHeading) }
var currentSpeedMps by remember { mutableFloatStateOf(245f) } // ~880 km/h cruise
var lastGpsTimestamp by remember { mutableLongStateOf(0L) }
var isDeadReckoning by remember { mutableStateOf(false) }
var manualHeadingOverride by remember { mutableStateOf(false) }
// Listen to raw hardware GPS (Works 100% offline in Airplane Mode)
DisposableEffect(hasPermissions) {
val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
val listener = object : LocationListener {
override fun onLocationChanged(loc: Location) {
currentLat = loc.latitude
currentLon = loc.longitude
if (loc.hasBearing() && loc.bearing != 0f) currentBearing = loc.bearing
if (loc.hasSpeed() && loc.speed > 50f) currentSpeedMps = loc.speed
lastGpsTimestamp = System.currentTimeMillis()
isDeadReckoning = false
}
}
if (hasPermissions) {
try {
lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 2000L, 0f, listener)
} catch (_: Exception) {}
}
onDispose { lm.removeUpdates(listener) }
}
// Dead-Reckoning Ticker (Extrapolates position when away from window seat)
LaunchedEffect(Unit) {
while (true) {
delay(1000L)
val now = System.currentTimeMillis()
if (lastGpsTimestamp > 0L && (now - lastGpsTimestamp) > 10_000L) {
isDeadReckoning = true
val distMeters = currentSpeedMps * 1.0
val R = 6371000.0
val brng = Math.toRadians(currentBearing.toDouble())
val lat1 = Math.toRadians(currentLat)
val lon1 = Math.toRadians(currentLon)
val lat2 = asin(sin(lat1) * cos(distMeters / R) + cos(lat1) * sin(distMeters / R) * cos(brng))
val lon2 = lon1 + atan2(sin(brng) * sin(distMeters / R) * cos(lat1), cos(distMeters / R) - sin(lat1) * sin(lat2))
currentLat = Math.toDegrees(lat2)
currentLon = Math.toDegrees(lon2)
}
}
}
Scaffold(
containerColor = OledBlack,
bottomBar = {
NavigationBar(
containerColor = CardSurface,
contentColor = TextPrimary
) {
NavigationBarItem(
selected = selectedTab == 0,
onClick = { selectedTab = 0 },
icon = { Icon(Icons.Rounded.FlightTakeoff, contentDescription = null) },
label = { Text("Flight & Seat") },
colors = NavigationBarItemDefaults.colors(
selectedIconColor = OledBlack,
selectedTextColor = WarmGold,
indicatorColor = WarmGold
)
)
NavigationBarItem(
selected = selectedTab == 1,
onClick = {
if (!hasPermissions) {
permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.CAMERA))
}
selectedTab = 1
},
icon = { Icon(Icons.Rounded.Explore, contentDescription = null) },
label = { Text("Live AR Qibla") },
colors = NavigationBarItemDefaults.colors(
selectedIconColor = OledBlack,
selectedTextColor = WarmGold,
indicatorColor = WarmGold
)
)
}
}
) { padding ->
Box(modifier = Modifier.padding(padding).fillMaxSize()) {
if (selectedTab == 0) {
FlightSetupScreen(
flightNumber = flightNumber,
onFlightNumberChange = { flightNumber = it },
seatNumber = seatNumber,
onSeatNumberChange = { seatNumber = it },
seatInfo = seatInfo,
selectedPreset = selectedPreset,
onPresetSelect = {
selectedPreset = it
currentLat = it.depLat
currentLon = it.depLon
currentBearing = it.defaultHeading
},
depHour = depHour,
onDepHourChange = { depHour = it },
schedule = schedule,
onLaunchHud = {
if (!hasPermissions) {
permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.CAMERA))
}
selectedTab = 1
}
)
} else {
LiveArHudScreen(
flightNumber = flightNumber,
seatInfo = seatInfo,
currentLat = currentLat,
currentLon = currentLon,
currentBearing = currentBearing,
onBearingChange = {
currentBearing = it
manualHeadingOverride = true
},
isDeadReckoning = isDeadReckoning,
hasGpsLock = lastGpsTimestamp > 0L && !isDeadReckoning,
schedule = schedule
)
}
}
}
}
@Composable
fun FlightSetupScreen(
flightNumber: String,
onFlightNumberChange: (String) -> Unit,
seatNumber: String,
onSeatNumberChange: (String) -> Unit,
seatInfo: SeatAnalysis,
selectedPreset: FlightPreset,
onPresetSelect: (FlightPreset) -> Unit,
depHour: Int,
onDepHourChange: (Int) -> Unit,
schedule: List,
onLaunchHud: () -> Unit
) {
LazyColumn(
modifier = Modifier
.fillMaxSize()
.padding(horizontal = 16.dp),
verticalArrangement = Arrangement.spacedBy(14.dp),
contentPadding = PaddingValues(top = 18.dp, bottom = 24.dp)
) {
item {
Row(verticalAlignment = Alignment.CenterVertically) {
Icon(Icons.Rounded.Mosque, contentDescription = null, tint = WarmGold, modifier = Modifier.size(26.dp))
Spacer(Modifier.width(10.dp))
Column {
Text("INFLIGHT QIBLA", color = WarmGold, fontWeight = FontWeight.Bold, fontSize = 18.sp, letterSpacing = 1.5.sp)
Text("Offline Route & Cabin Orientation", color = TextMuted, fontSize = 12.sp)
}
}
}
// Flight & Seat Inputs Card
item {
Column(
modifier = Modifier
.fillMaxWidth()
.clip(RoundedCornerShape(18.dp))
.background(CardSurface)
.border(1.dp, CardBorder, RoundedCornerShape(18.dp))
.padding(16.dp),
verticalArrangement = Arrangement.spacedBy(12.dp)
) {
Text("1. Flight & Seat Details", color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
OutlinedTextField(
value = flightNumber,
onValueChange = onFlightNumberChange,
label = { Text("Flight No.") },
singleLine = true,
modifier = Modifier.weight(1f),
colors = OutlinedTextFieldDefaults.colors(
focusedBorderColor = WarmGold,
unfocusedBorderColor = CardBorder,
focusedTextColor = TextPrimary,
unfocusedTextColor = TextPrimary
)
)
OutlinedTextField(
value = seatNumber,
onValueChange = onSeatNumberChange,
label = { Text("Seat (e.g. 24A)") },
singleLine = true,
modifier = Modifier.weight(1f),
colors = OutlinedTextFieldDefaults.colors(
focusedBorderColor = WarmGold,
unfocusedBorderColor = CardBorder,
focusedTextColor = TextPrimary,
unfocusedTextColor = TextPrimary
)
)
}
// Route Selector Pills
Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
FlightPresets.forEach { preset ->
val active = preset.code == selectedPreset.code
Box(
modifier = Modifier
.weight(1f)
.clip(RoundedCornerShape(10.dp))
.background(if (active) WarmGold.copy(alpha = 0.18f) else OledBlack)
.border(1.dp, if (active) WarmGold else CardBorder, RoundedCornerShape(10.dp))
.clickable { onPresetSelect(preset) }
.padding(vertical = 8.dp),
contentAlignment = Alignment.Center
) {
Text(
preset.code,
color = if (active) WarmGold else TextMuted,
fontWeight = FontWeight.Bold,
fontSize = 12.sp
)
}
}
}
// Departure Hour Quick Stepper (MYT)
Row(
modifier = Modifier.fillMaxWidth(),
horizontalArrangement = Arrangement.SpaceBetween,
verticalAlignment = Alignment.CenterVertically
) {
Text("Departure (MYT):", color = TextMuted, fontSize = 13.sp)
Row(verticalAlignment = Alignment.CenterVertically) {
IconButton(onClick = { onDepHourChange((depHour + 23) % 24) }) {
Icon(Icons.Rounded.RemoveCircleOutline, contentDescription = null, tint = WarmGold)
}
Text(
String.format("%02d:00 MYT", depHour),
color = TextPrimary,
fontWeight = FontWeight.Bold,
fontSize = 14.sp
)
IconButton(onClick = { onDepHourChange((depHour + 1) % 24) }) {
Icon(Icons.Rounded.AddCircleOutline, contentDescription = null, tint = WarmGold)
}
}
}
// Seat GPS Lock Advisor Banner
Row(
modifier = Modifier
.fillMaxWidth()
.clip(RoundedCornerShape(12.dp))
.background(if (seatInfo.isWindow) EmeraldLive.copy(alpha = 0.12f) else AmberEst.copy(alpha = 0.12f))
.padding(12.dp),
verticalAlignment = Alignment.CenterVertically
) {
Icon(
if (seatInfo.isWindow) Icons.Rounded.GpsFixed else Icons.Rounded.AirlineSeatReclineNormal,
contentDescription = null,
tint = if (seatInfo.isWindow) EmeraldLive else AmberEst,
modifier = Modifier.size(22.dp)
)
Spacer(Modifier.width(10.dp))
Column {
Text(
"${seatInfo.seatCode} • ${seatInfo.type}",
color = if (seatInfo.isWindow) EmeraldLive else AmberEst,
fontWeight = FontWeight.Bold,
fontSize = 13.sp
)
Text(seatInfo.gpsAdvice, color = TextPrimary, fontSize = 12.sp, lineHeight = 16.sp)
}
}
}
}
// Calculated Route Prayer & Qibla Schedule
item {
Text(
"2. Calculated Route Prayer & Qibla Plan",
color = TextPrimary,
fontWeight = FontWeight.SemiBold,
fontSize = 15.sp
)
}
items(schedule) { item ->
Row(
modifier = Modifier
.fillMaxWidth()
.clip(RoundedCornerShape(14.dp))
.background(if (item.isInFlight) WarmGold.copy(alpha = 0.10f) else CardSurface)
.border(
1.dp,
if (item.isInFlight) WarmGold else CardBorder,
RoundedCornerShape(14.dp)
)
.padding(14.dp),
horizontalArrangement = Arrangement.SpaceBetween,
verticalAlignment = Alignment.CenterVertically
) {
Column(modifier = Modifier.weight(1.2f)) {
Row(verticalAlignment = Alignment.CenterVertically) {
Text(item.name, color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
if (item.isInFlight) {
Spacer(Modifier.width(6.dp))
Text(
"IN FLIGHT",
color = OledBlack,
fontWeight = FontWeight.ExtraBold,
fontSize = 9.sp,
modifier = Modifier
.clip(RoundedCornerShape(4.dp))
.background(WarmGold)
.padding(horizontal = 5.dp, vertical = 2.dp)
)
}
}
Spacer(Modifier.height(4.dp))
Text("${item.timeMyt} MYT  •  ${item.timeJst} JST", color = TextMuted, fontSize = 12.sp)
}
Column(horizontalAlignment = Alignment.End, modifier = Modifier.weight(1f)) {
Text(
"Qibla ${item.qiblaTrueDeg.toInt()}°",
color = WarmGold,
fontWeight = FontWeight.Bold,
fontSize = 13.sp
)
Text(
relativeDirectionText(item.qiblaRelativeToNoseDeg),
color = TextPrimary,
fontSize = 11.sp,
textAlign = TextAlign.End
)
}
}
}
item {
Button(
onClick = onLaunchHud,
modifier = Modifier.fillMaxWidth().height(52.dp),
colors = ButtonDefaults.buttonColors(containerColor = WarmGold, contentColor = OledBlack),
shape = RoundedCornerShape(14.dp)
) {
Icon(Icons.Rounded.CameraAlt, contentDescription = null)
Spacer(Modifier.width(8.dp))
Text("Open In-Flight AR Qibla HUD", fontWeight = FontWeight.Bold, fontSize = 15.sp)
}
}
}
}
@Composable
fun LiveArHudScreen(
flightNumber: String,
seatInfo: SeatAnalysis,
currentLat: Double,
currentLon: Double,
currentBearing: Float,
onBearingChange: (Float) -> Unit,
isDeadReckoning: Boolean,
hasGpsLock: Boolean,
schedule: List
) {
val context = LocalContext.current
val lifecycleOwner = LocalLifecycleOwner.current
var cameraEnabled by remember { mutableStateOf(true) }
val qiblaTrue = remember(currentLat, currentLon) {
Qibla(Coordinates(currentLat, currentLon)).direction.toFloat()
}
val qiblaRelative = ((qiblaTrue - currentBearing + 360f) % 360f)
// Live prayer times at current aircraft coordinates
val livePrayers = remember(currentLat, currentLon) {
val params = CalculationMethod.SINGAPORE.parameters.copy(madhab = Madhab.SHAFI)
PrayerTimes(Coordinates(currentLat, currentLon), DateComponents.from(Date()), params)
}
val fmtMyt = remember { SimpleDateFormat("hh:mm a", Locale.US).apply { timeZone = TimeZone.getTimeZone("Asia/Kuala_Lumpur") } }
val fmtJst = remember { SimpleDateFormat("hh:mm a", Locale.US).apply { timeZone = TimeZone.getTimeZone("Asia/Tokyo") } }
Box(modifier = Modifier.fillMaxSize().background(OledBlack)) {
// Background CameraX Feed (Optional toggle to save battery)
if (cameraEnabled && ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
AndroidView(
factory = { ctx ->
PreviewView(ctx).apply {
layoutParams = ViewGroup.LayoutParams(
ViewGroup.LayoutParams.MATCH_PARENT,
ViewGroup.LayoutParams.MATCH_PARENT
)
}
},
modifier = Modifier.fillMaxSize(),
update = { previewView ->
val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
cameraProviderFuture.addListener({
val cameraProvider = cameraProviderFuture.get()
val preview = Preview.Builder().build().also {
it.setSurfaceProvider(previewView.surfaceProvider)
}
try {
cameraProvider.unbindAll()
cameraProvider.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview)
} catch (_: Exception) {}
}, ContextCompat.getMainExecutor(context))
}
)
// Dark vignette over camera so gold HUD stays crisp
Box(
modifier = Modifier
.fillMaxSize()
.background(
Brush.verticalGradient(
colors = listOf(OledBlack.copy(alpha = 0.85f), OledBlack.copy(alpha = 0.45f), OledBlack.copy(alpha = 0.92f))
)
)
)
}
Column(
modifier = Modifier
.fillMaxSize()
.padding(16.dp),
verticalArrangement = Arrangement.SpaceBetween
) {
// Top Status Bar (GPS Mode + Coordinates)
Row(
modifier = Modifier
.fillMaxWidth()
.clip(RoundedCornerShape(14.dp))
.background(CardSurface.copy(alpha = 0.9f))
.border(1.dp, CardBorder, RoundedCornerShape(14.dp))
.padding(12.dp),
horizontalArrangement = Arrangement.SpaceBetween,
verticalAlignment = Alignment.CenterVertically
) {
Column {
Row(verticalAlignment = Alignment.CenterVertically) {
Box(
modifier = Modifier
.size(8.dp)
.clip(CircleShape)
.background(
when {
hasGpsLock -> EmeraldLive
isDeadReckoning -> AmberEst
else -> TextMuted
}
)
)
Spacer(Modifier.width(6.dp))
Text(
when {
hasGpsLock -> "LIVE WINDOW GPS LOCK"
isDeadReckoning -> "DEAD RECKONING (EST.)"
else -> "ROUTE STANDBY (HOLD TO WINDOW)"
},
color = when {
hasGpsLock -> EmeraldLive
isDeadReckoning -> AmberEst
else -> TextMuted
},
fontWeight = FontWeight.Bold,
fontSize = 11.sp
)
}
Spacer(Modifier.height(2.dp))
Text(
String.format(Locale.US, "%.3f°N, %.3f°E • Seat %s", currentLat, currentLon, seatInfo.seatCode),
color = TextPrimary,
fontSize = 12.sp
)
}
IconButton(onClick = { cameraEnabled = !cameraEnabled }) {
Icon(
if (cameraEnabled) Icons.Rounded.Videocam else Icons.Rounded.VideocamOff,
contentDescription = "Toggle Camera",
tint = WarmGold
)
}
}
// Center Cabin-Calibrated AR Qibla Ring
Column(
modifier = Modifier.fillMaxWidth(),
horizontalAlignment = Alignment.CenterHorizontally
) {
Text(
"POINT TOP OF PHONE TOWARD COCKPIT",
color = WarmGold,
fontWeight = FontWeight.Bold,
fontSize = 11.sp,
letterSpacing = 1.2.sp
)
Spacer(Modifier.height(12.dp))
Box(modifier = Modifier.size(250.dp), contentAlignment = Alignment.Center) {
Canvas(modifier = Modifier.fillMaxSize()) {
val center = Offset(size.width / 2f, size.height / 2f)
val radius = size.minDimension / 2.2f
// Outer compass ring
drawCircle(
color = WarmGold.copy(alpha = 0.35f),
radius = radius,
center = center,
style = Stroke(width = 3.dp.toPx())
)
// Aircraft Nose Marker at Top (0 deg)
val nosePath = Path().apply {
moveTo(center.x, center.y - radius - 14.dp.toPx())
lineTo(center.x - 10.dp.toPx(), center.y - radius + 4.dp.toPx())
lineTo(center.x + 10.dp.toPx(), center.y - radius + 4.dp.toPx())
close()
}
drawPath(nosePath, color = TextPrimary)
// Subtle aircraft fuselage silhouette
drawLine(
color = TextMuted.copy(alpha = 0.35f),
start = Offset(center.x, center.y - radius * 0.55f),
end = Offset(center.x, center.y + radius * 0.55f),
strokeWidth = 6.dp.toPx(),
cap = StrokeCap.Round
)
drawLine(
color = TextMuted.copy(alpha = 0.35f),
start = Offset(center.x - radius * 0.6f, center.y),
end = Offset(center.x + radius * 0.6f, center.y),
strokeWidth = 5.dp.toPx(),
cap = StrokeCap.Round
)
// Rotating Qibla Pointer relative to Plane Nose
rotate(degrees = qiblaRelative, pivot = center) {
drawLine(
color = WarmGold,
start = center,
end = Offset(center.x, center.y - radius * 0.85f),
strokeWidth = 5.dp.toPx(),
cap = StrokeCap.Round
)
val arrowHead = Path().apply {
moveTo(center.x, center.y - radius * 0.95f)
lineTo(center.x - 14.dp.toPx(), center.y - radius * 0.72f)
lineTo(center.x + 14.dp.toPx(), center.y - radius * 0.72f)
close()
}
drawPath(arrowHead, color = WarmGold)
}
}
Column(horizontalAlignment = Alignment.CenterHorizontally) {
Text("${qiblaRelative.toInt()}°", color = WarmGold, fontWeight = FontWeight.ExtraBold, fontSize = 32.sp)
Text("FROM NOSE", color = TextMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold)
}
}
Spacer(Modifier.height(8.dp))
Text(
relativeDirectionText(qiblaRelative),
color = TextPrimary,
fontWeight = FontWeight.Bold,
fontSize = 16.sp
)
Text(
"True Qibla: ${qiblaTrue.toInt()}° • Plane Heading: ${currentBearing.toInt()}°",
color = TextMuted,
fontSize = 12.sp
)
}
// Bottom Live Subuh Card + Plane Heading Fine-Tuner
Column(
modifier = Modifier
.fillMaxWidth()
.clip(RoundedCornerShape(16.dp))
.background(CardSurface.copy(alpha = 0.92f))
.border(1.dp, CardBorder, RoundedCornerShape(16.dp))
.padding(14.dp),
verticalArrangement = Arrangement.spacedBy(8.dp)
) {
val subuhInFlight = schedule.firstOrNull()
Row(
modifier = Modifier.fillMaxWidth(),
horizontalArrangement = Arrangement.SpaceBetween,
verticalAlignment = Alignment.CenterVertically
) {
Column {
Text("ESTIMATED IN-FLIGHT SUBUH", color = WarmGold, fontWeight = FontWeight.Bold, fontSize = 11.sp)
Text(
if (subuhInFlight != null) "${subuhInFlight.timeMyt} MYT / ${subuhInFlight.timeJst} JST"
else "${fmtMyt.format(livePrayers.fajr)} MYT / ${fmtJst.format(livePrayers.fajr)} JST",
color = TextPrimary,
fontWeight = FontWeight.Bold,
fontSize = 15.sp
)
}
Text(
flightNumber,
color = WarmGold,
fontWeight = FontWeight.Bold,
fontSize = 13.sp,
modifier = Modifier
.clip(RoundedCornerShape(8.dp))
.background(WarmGold.copy(alpha = 0.15f))
.padding(horizontal = 10.dp, vertical = 4.dp)
)
}
// Plane Heading Slider (Match with seatback flight map if GPS heading isn't locked)
Text(
"Match Plane Heading to Seatback Map: ${currentBearing.toInt()}°",
color = TextMuted,
fontSize = 11.sp
)
Slider(
value = currentBearing,
onValueChange = onBearingChange,
valueRange = 0f..360f,
colors = SliderDefaults.colors(thumbColor = WarmGold, activeTrackColor = WarmGold)
)
}
}
}
}
