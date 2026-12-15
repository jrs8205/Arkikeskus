package org.jrs82.fsclock.mobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import androidx.activity.compose.BackHandler
import androidx.appcompat.content.res.AppCompatResources
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.jrs82.fsclock.BuildConfig
import org.jrs82.fsclock.R
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.maps.Style
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import java.net.HttpURLConnection
import java.net.URL

/**
 * Kelikamerakartta natiivina Compose-näkymänä (korvasi View-pohjaisen RoadCamerasFragmentin).
 * Logiikka replikoitu 1:1: MML-rasteritausta, kaikki ~800 kamera-ikonia kerralla
 * (SymbolLayer, ei klusterointia), ennakoiva nimihaku (max 8), markerin/ehdotuksen
 * napautus avaa täysikokoisen kamerakuvan. Data: [WeathercamRepository] (koskematta).
 * Kartta on MapView AndroidView'na ([rememberMapViewWithLifecycle]) — MapLibrella ei ole
 * Compose-API:a; elinkaari + vapautus hoidetaan apurissa.
 */

private const val CAM_SRC = "cameras"
private const val CAM_LAYER_POINTS = "cam-points"
private const val CAM_ICON = "cam-icon"
private val CAM_FINLAND = LatLng(64.5, 26.0)

private class CamImage(val presetId: String, val title: String)

@Composable
internal fun RoadCamerasScreen() {
    val context = LocalContext.current
    val resources = LocalResources.current
    val mapView = rememberMapViewWithLifecycle()
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current

    var query by remember { mutableStateOf("") }
    var suggestions by remember { mutableStateOf<List<WeathercamStation>>(emptyList()) }
    var status by remember { mutableStateOf<String?>(null) }
    var statusAutoHide by remember { mutableIntStateOf(0) }
    val openImage = remember { mutableStateOf<CamImage?>(null) }
    var mapRef by remember { mutableStateOf<MapLibreMap?>(null) }
    var camSource by remember { mutableStateOf<GeoJsonSource?>(null) }
    var stations by remember { mutableStateOf<List<WeathercamStation>?>(null) }

    // Kartan alustus: asetukset, alkukamera (koko Suomi), klikkihaku, MML-tyyli + kamerakerros.
    LaunchedEffect(mapView) {
        mapView.getMapAsync { m ->
            m.uiSettings.isRotateGesturesEnabled = false
            m.uiSettings.isTiltGesturesEnabled = false
            m.moveCamera(CameraUpdateFactory.newLatLngZoom(CAM_FINLAND, 4.5))
            m.addOnMapClickListener { point ->
                val screen = m.projection.toScreenLocation(point)
                val hits = m.queryRenderedFeatures(screen, CAM_LAYER_POINTS)
                if (hits.isNotEmpty()) {
                    val f = hits[0]
                    val pid = f.getStringProperty("presetId") ?: ""
                    if (pid.isNotEmpty()) {
                        openImage.value = CamImage(
                            pid,
                            camTitle(f.getStringProperty("name") ?: "", f.getStringProperty("presetName")),
                        )
                    }
                    true
                } else {
                    false
                }
            }
            m.setStyle(Style.Builder().fromJson(buildMmlStyleJson())) { style ->
                style.addImage(CAM_ICON, drawableToBitmap(context, R.drawable.mobile_ic_camera_marker))
                val src = GeoJsonSource(CAM_SRC, FeatureCollection.fromFeatures(ArrayList()))
                style.addSource(src)
                val points = SymbolLayer(CAM_LAYER_POINTS, CAM_SRC)
                points.setProperties(
                    PropertyFactory.iconImage(CAM_ICON),
                    PropertyFactory.iconAllowOverlap(true),
                    PropertyFactory.iconIgnorePlacement(true),
                    // Ikoni pienenee kaukana (koko Suomi ei tukkoinen) ja kasvaa lähellä.
                    PropertyFactory.iconSize(
                        Expression.interpolate(
                            Expression.linear(), Expression.zoom(),
                            Expression.stop(4, 0.35f),
                            Expression.stop(9, 0.7f),
                            Expression.stop(13, 1.0f),
                        ),
                    ),
                )
                style.addLayer(points)
                mapRef = m
                camSource = src
            }
        }
    }

    // Kamerat: muistivälimuisti heti, täydennys repositorystä (callback pääsäikeellä).
    LaunchedEffect(camSource) {
        if (camSource == null) return@LaunchedEffect
        val ready = WeathercamRepository.get().peek()
        if (!ready.isNullOrEmpty()) {
            stations = ready
        } else {
            status = resources.getString(R.string.cameras_loading_all)
        }
        WeathercamRepository.get().load(context, false) { result, error ->
            if (result.isNullOrEmpty()) {
                status = resources.getString(
                    if (error != null) R.string.cameras_load_failed else R.string.cameras_none,
                )
            } else {
                stations = result
            }
        }
    }

    // FeatureCollection rakennetaan taustasäikeessä (~800 asemaa) — ei nykimistä pääsäikeellä.
    LaunchedEffect(stations, camSource) {
        val src = camSource ?: return@LaunchedEffect
        val list = stations ?: return@LaunchedEffect
        val fc = withContext(Dispatchers.Default) {
            val feats = ArrayList<Feature>()
            for (s in list) {
                if (s.presets.isEmpty()) continue
                val f = Feature.fromGeometry(Point.fromLngLat(s.lon, s.lat))
                f.addStringProperty("name", s.name)
                f.addStringProperty("presetId", s.presets[0].id)
                f.addStringProperty("presetName", s.presets[0].presentationName)
                feats.add(f)
            }
            FeatureCollection.fromFeatures(feats)
        }
        src.setGeoJson(fc)
        status = resources.getString(R.string.cameras_loaded)
        statusAutoHide++
    }

    // "Kamerat ladattu" piilotetaan 2,5 s kuluttua (kuten View-versiossa).
    LaunchedEffect(statusAutoHide) {
        if (statusAutoHide > 0) {
            delay(2500)
            status = null
        }
    }

    // Hakuehdotukset: debounce 280 ms + haku taustasäikeessä (~800 asemaa) — ei nykimistä
    // pääsäikeellä joka näppäimenpainalluksella. LaunchedEffect-avain (query) peruu vanhentuneet
    // haut. Sama malli kuin TransitScreenin haku.
    LaunchedEffect(query) {
        val q = query.trim()
        if (q.length < 2) {
            suggestions = emptyList()
            return@LaunchedEffect
        }
        delay(280)
        val hits = withContext(Dispatchers.Default) { WeathercamRepository.get().search(q).take(8) }
        suggestions = hits
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(factory = { mapView }, modifier = Modifier.fillMaxSize())

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 12.dp, top = 10.dp, end = 12.dp),
        ) {
            SearchTextField(
                value = query,
                onValueChange = { q ->
                    // Pelkkä tilan päivitys; varsinainen haku tehdään debouncatusti LaunchedEffectissä.
                    query = q
                },
                placeholder = stringResource(R.string.cameras_search_hint),
                onClear = {
                    // Tyhjennys palauttaa koko Suomen yleisnäkymään (kuten View-versiossa).
                    query = ""
                    suggestions = emptyList()
                    mapRef?.animateCamera(CameraUpdateFactory.newLatLngZoom(CAM_FINLAND, 4.5))
                },
                onSearch = {
                    suggestions = emptyList()
                    if (query.trim().length >= 2) {
                        val hits = WeathercamRepository.get().search(query)
                        if (hits.isNotEmpty()) {
                            val s = hits[0]
                            mapRef?.animateCamera(
                                CameraUpdateFactory.newLatLngZoom(LatLng(s.lat, s.lon), 11.0),
                            )
                        }
                    }
                },
            )
            if (suggestions.isNotEmpty()) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 6.dp,
                ) {
                    Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        suggestions.forEach { s ->
                            Text(
                                s.name,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        // Valinta: lennä asemalle ja avaa sen kamerakuva suoraan.
                                        suggestions = emptyList()
                                        keyboard?.hide()
                                        focusManager.clearFocus()
                                        mapRef?.animateCamera(
                                            CameraUpdateFactory.newLatLngZoom(LatLng(s.lat, s.lon), 12.0),
                                        )
                                        if (s.presets.isNotEmpty()) {
                                            val p = s.presets[0]
                                            openImage.value = CamImage(p.id, camTitle(s.name, p.presentationName))
                                        }
                                    }
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                }
            }
        }

        status?.let {
            MapStatusChip(
                it,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 24.dp),
            )
        }

        openImage.value?.let { img ->
            CameraImageOverlay(img) { openImage.value = null }
        }
    }
}

/** Täysikokoinen kamerakuva tummalla overlaylla; napautus mihin tahansa tai Sulje sulkee. */
@Composable
private fun CameraImageOverlay(img: CamImage, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    var bmp by remember(img.presetId) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(img.presetId) {
        bmp = withContext(Dispatchers.IO) {
            downloadFullCamImage("https://weathercam.digitraffic.fi/" + img.presetId + ".jpg")
        }
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xDD000000))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClose,
            ),
    ) {
        Column(
            modifier = Modifier
                .align(Alignment.Center)
                .fillMaxWidth()
                .padding(16.dp),
        ) {
            Text(
                img.title,
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(bottom = 8.dp),
            )
            val b = bmp
            if (b != null) {
                Image(
                    bitmap = b.asImageBitmap(),
                    contentDescription = stringResource(R.string.cameras_image, img.title),
                    modifier = Modifier.fillMaxWidth(),
                    contentScale = ContentScale.FillWidth,
                )
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(200.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    ArkiProgressIndicator()
                }
            }
            Text(
                stringResource(R.string.common_close),
                color = colorResource(R.color.mobile_accent),
                fontSize = 16.sp,
                modifier = Modifier
                    .align(Alignment.End)
                    .clickable(onClick = onClose)
                    .padding(12.dp),
            )
        }
    }
}

private fun camTitle(name: String, presetName: String?): String =
    if (presetName.isNullOrEmpty()) name else "$name · $presetName"

/** MML-taustakartan tyyli-JSON (sama kuin RoadCamerasFragment.buildMmlStyleJson). */
// buildMmlStyleJson siirretty MapLibreCompose.kt:hen (jaettu lenkkikartan kanssa).

/** Renderöi vektoridrawablen bitmapiksi MapLibren SymbolLayer-ikoniksi. */
private fun drawableToBitmap(context: Context, resId: Int): Bitmap {
    val d = AppCompatResources.getDrawable(context, resId)!!
    val w = maxOf(1, d.intrinsicWidth)
    val h = maxOf(1, d.intrinsicHeight)
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    d.setBounds(0, 0, w, h)
    d.draw(c)
    return bmp
}

/** Suurin sallittu kameran JPG-tavumäärä (cam-kuvat ~0,1–0,4 Mt → 8 Mt = reilu turvakatto
 *  poikkeavaa/loputonta runkoa vastaan). */
private const val MAX_CAM_IMAGE_BYTES = 8 * 1024 * 1024

/** Kohderesoluutio täyskuvalle: tyypillinen cam (1280×720) dekoodautuu täysilaatuisena, mutta
 *  poikkeuksellisen suuret kuvat alinäytteistetään → ei OOM:ia. */
private const val CAM_TARGET_PX = 1280

/** Lataa täysikokoisen kamerakuvan. EI Authorization-headeria — weathercam palauttaa sille 400.
 *  Luetaan tavukatolla ja dekoodataan kaksivaiheisesti (bounds → inSampleSize), ettei iso JPG
 *  kaada sovellusta OutOfMemoryErroriin (sama malli kuin ImageLoaderin pikkukuvilla). */
private fun downloadFullCamImage(urlStr: String): Bitmap? {
    var conn: HttpURLConnection? = null
    return try {
        conn = URL(urlStr).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 15000
        conn.setRequestProperty("Digitraffic-User", "Arkikeskus/" + BuildConfig.VERSION_NAME)
        if (conn.responseCode != 200) {
            null
        } else {
            val data = conn.inputStream.use { readCappedBytes(it, MAX_CAM_IMAGE_BYTES) }
            if (data == null) {
                null
            } else {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(data, 0, data.size, opts)
                opts.inSampleSize = camSampleSize(opts.outWidth, opts.outHeight, CAM_TARGET_PX)
                opts.inJustDecodeBounds = false
                BitmapFactory.decodeByteArray(data, 0, data.size, opts)
            }
        }
    } catch (e: Exception) {
        null
    } finally {
        conn?.disconnect()
    }
}

/** Lukee virran muistiin tavukatolla; palauttaa null jos koko ylittää [max] (suoja OOM:ia vastaan). */
private fun readCappedBytes(input: java.io.InputStream, max: Int): ByteArray? {
    val bos = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (true) {
        val n = input.read(buf)
        if (n <= 0) break
        bos.write(buf, 0, n)
        if (bos.size() > max) return null
    }
    return bos.toByteArray()
}

private fun camSampleSize(w: Int, h: Int, target: Int): Int {
    if (w <= 0 || h <= 0) return 1
    var sample = 1
    while (w / sample > target * 2 || h / sample > target * 2) sample *= 2
    return sample
}
