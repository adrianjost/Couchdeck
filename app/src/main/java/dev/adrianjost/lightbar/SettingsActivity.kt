package dev.adrianjost.lightbar

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key as pressedKey
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.IOException

/** The only screen of the app: connection, light/switch selection, layout and trigger button. */
private const val RAIL_SETTLE_MS = 160L

class SettingsActivity : ComponentActivity(), HaClient.Listener {

    private lateinit var prefs: Prefs
    private val handler = Handler(Looper.getMainLooper())
    private var client: HaClient? = null
    private var server: PhoneSetupServer? = null

    private var status by mutableStateOf("Not connected yet")
    private val allLights = mutableStateListOf<LightRef>()
    private val selected = mutableStateListOf<LightRef>()
    private var anchor by mutableStateOf(Anchor.RIGHT)
    private var cardStyle by mutableStateOf(CardStyle.WIDE)
    private var perRow by mutableIntStateOf(1)
    private var switchPerRow by mutableIntStateOf(0)
    private var grid by mutableStateOf(false)
    private var gridColumns by mutableIntStateOf(4)
    private var edgeGap by mutableIntStateOf(24)
    private var scale by mutableIntStateOf(100)
    private var autoClose by mutableIntStateOf(10)
    private var gesture by mutableStateOf(Gesture.HOLD)
    private val triggerKeys = mutableStateListOf<Int>()
    private var capturing by mutableStateOf(false)
    private var captureHint by mutableStateOf("")
    private var serviceEnabled by mutableStateOf(false)
    private var pairingUrl by mutableStateOf<String?>(null)
    private var pairingQr by mutableStateOf<ImageBitmap?>(null)

    /** Id of the light that is currently picked up for sorting, if any. */
    private var grabbed by mutableStateOf<String?>(null)

    /** Id of the item whose name is being edited, if any. */
    private var renaming by mutableStateOf<String?>(null)

    /** Item whose Rename button gets the focus back once editing ends. */
    private var refocus by mutableStateOf<String?>(null)

    /** Settings page shown next to the navigation rail. */
    private var page by mutableStateOf(Page.ITEMS)

    /** Rail entry with the focus; becomes [page] once the focus rests there for a moment. */
    private var railFocus by mutableStateOf(Page.ITEMS)

    /** Whether the focus is inside the page content (Back then returns to the rail). */
    private var inContent by mutableStateOf(false)

    private val railRequesters = Page.entries.associateWith { FocusRequester() }

    /** Area name per entity id, if Home Assistant shared its registries. */
    private val areaOf = mutableStateMapOf<String, String>()

    /** Filters of the Add items page; null means all. */
    private var addKind by mutableStateOf<Kind?>(null)
    private var addArea by mutableStateOf<String?>(null)

    /** Result of the last restore, shown on the Backup page. */
    private var backupStatus by mutableStateOf("")

    /** Key whose release still has to be swallowed after it was captured. */
    private var swallowUp = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        loadFromPrefs()
        setContent { Screen() }
    }

    /** Copies the stored settings into the screen state, on start and after a restore. */
    private fun loadFromPrefs() {
        selected.clear()
        selected.addAll(prefs.lights)
        anchor = prefs.anchor
        cardStyle = prefs.cardStyle
        perRow = prefs.perRow
        switchPerRow = prefs.switchPerRow
        grid = prefs.grid
        gridColumns = prefs.gridColumns
        edgeGap = prefs.edgeGap
        scale = prefs.scale
        autoClose = prefs.autoCloseSeconds
        gesture = prefs.gesture
        triggerKeys.clear()
        triggerKeys.addAll(prefs.triggerKeys)
    }

    override fun onResume() {
        super.onResume()
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        serviceEnabled = enabled.orEmpty().contains("$packageName/")
        connect()
    }

    override fun onPause() {
        super.onPause()
        LightBarService.instance?.endPreview()
        stopCapture()
        stopPairing()
        grabbed = null
        client?.close()
        client = null
    }

    // ------------------------------------------------------- Home Assistant

    private fun connect() {
        client?.close()
        client = null
        if (prefs.url.isBlank() || prefs.token.isBlank()) {
            status = "Not connected yet"
            return
        }
        client = HaClient(prefs.url, prefs.token, this, withAreas = true).also { it.connect() }
    }

    override fun onStatus(status: HaClient.Status) {
        this.status = when (status) {
            HaClient.Status.CONNECTING -> "Connecting to ${prefs.url}…"
            HaClient.Status.CONNECTED -> "Connected to ${prefs.url}"
            HaClient.Status.AUTH_FAILED -> "The token was rejected by ${prefs.url}"
            HaClient.Status.DISCONNECTED -> "Cannot reach ${prefs.url}, retrying…"
        }
    }

    override fun onStates(states: List<JSONObject>) {
        val found = states.flatMap {
            val id = it.optString("entity_id")
            val attrs = it.optJSONObject("attributes")
            val name = attrs?.optString("friendly_name").orEmpty().ifBlank { id }
            if (domainOf(id) == "media_player") {
                // Media players appear as one select per setting they offer (only reported while on).
                Facet.entries
                    .filter { facet -> (attrs?.optJSONArray(facet.listAttr)?.length() ?: 0) > 0 }
                    .map { facet -> LightRef("$id#${facet.key}", "$name ${facet.label}") }
            } else {
                listOf(LightRef(id, name))
            }
        }.sortedBy { it.name.lowercase() }
        allLights.clear()
        allLights.addAll(found)
    }

    override fun onStateChanged(state: JSONObject) {}

    override fun onAreas(areaOf: Map<String, String>) {
        this.areaOf.clear()
        this.areaOf.putAll(areaOf)
    }

    // -------------------------------------------------------- phone pairing

    private fun startPairing() {
        stopPairing()
        val ip = PhoneSetupServer.localIp()
        if (ip == null) {
            status = "This TV has no network address"
            return
        }
        for (port in 8765..8769) {
            val candidate = PhoneSetupServer(
                port, prefs.url, prefs.token.isNotBlank(), selected.toList(),
                backup = { includeToken -> prefs.exportJson(includeToken).toString(2) },
                onRestore = { text ->
                    // Runs on the web server's thread; preferences are safe to write from there.
                    prefs.importJson(text).also { error ->
                        if (error == null) handler.post {
                            loadFromPrefs()
                            LightBarService.instance?.reloadTriggerKeys()
                            backupStatus = "Restored from a backup. ${selected.size} items."
                            connect()
                            handler.postDelayed({ stopPairing() }, 500)
                        }
                    }
                },
            ) { url, token, names ->
                handler.post {
                    val reconnect = url != prefs.url || token != null
                    prefs.url = url
                    if (token != null) prefs.token = token
                    saveLights(selected.map { it.copy(name = names[it.id] ?: it.name) })
                    if (reconnect) connect()
                    // Give the confirmation page time to reach the phone before stopping.
                    handler.postDelayed({ stopPairing() }, 500)
                }
            }
            try {
                candidate.start()
            } catch (e: IOException) {
                continue
            }
            server = candidate
            val url = "http://$ip:$port"
            pairingUrl = url
            pairingQr = PhoneSetupServer.qrCode(url).asImageBitmap()
            return
        }
        status = "Could not start the setup page"
    }

    private fun stopPairing() {
        server?.stop()
        server = null
        pairingUrl = null
        pairingQr = null
    }

    // ------------------------------------------------------- trigger button

    private fun startCapture() {
        captureHint = "Press the remote button you want to use (Back cancels)…"
        capturing = true
        // The service records the key when it is running: it also sees buttons that apps never get.
        LightBarService.onKeyCaptured = { code -> saveTrigger(code) }
        LightBarService.captureMode = true
    }

    private fun stopCapture() {
        capturing = false
        LightBarService.captureMode = false
        LightBarService.onKeyCaptured = null
    }

    private fun saveTrigger(code: Int) {
        if (code !in triggerKeys) triggerKeys.add(code)
        storeTriggers()
        stopCapture()
    }

    private fun removeTrigger(code: Int) {
        triggerKeys.remove(code)
        storeTriggers()
    }

    private fun storeTriggers() {
        prefs.triggerKeys = triggerKeys.toList()
        LightBarService.instance?.reloadTriggerKeys()
    }

    /** Fallback while the accessibility service is off, and handling of Back / navigation keys. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (capturing) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_BACK -> stopCapture()
                    in LightBarService.RESERVED_KEYS -> captureHint = "That button is needed for navigation, pick another"
                    else -> saveTrigger(event.keyCode)
                }
                swallowUp = event.keyCode
            }
            return true
        }
        if (event.keyCode == swallowUp) {
            if (event.action == KeyEvent.ACTION_UP) swallowUp = -1
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    private fun openAccessibilitySettings() {
        val intents = listOf(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), Intent(Settings.ACTION_SETTINGS))
        for (intent in intents) {
            if (runCatching { startActivity(intent) }.isSuccess) return
        }
    }

    // --------------------------------------------------------------- lights

    private fun saveLights(lights: List<LightRef>) {
        selected.clear()
        selected.addAll(lights)
        prefs.lights = lights
        preview()
    }

    /** Shows a change in the overlay right away if it is open (Preview). */
    private fun preview() {
        LightBarService.instance?.refreshIfShown()
    }

    private fun cycleSize(ref: LightRef) {
        val next = TileSize.entries[(ref.tileSize.ordinal + 1) % TileSize.entries.size]
        saveLights(selected.map { if (it.id == ref.id) it.copy(size = next) else it })
    }

    private fun moveLight(id: String, by: Int) {
        val index = selected.indexOfFirst { it.id == id }
        val target = index + by
        if (index < 0 || target !in selected.indices) return
        saveLights(selected.toMutableList().apply { add(target, removeAt(index)) })
    }

    private fun cycleRate(ref: LightRef) {
        val next = (UPDATE_RATES.indexOfFirst { it.first == ref.intervalMs } + 1) % UPDATE_RATES.size
        saveLights(selected.map { if (it.id == ref.id) it.copy(intervalMs = UPDATE_RATES[next].first) else it })
    }

    // ------------------------------------------------------------------- UI

    @Composable
    private fun Screen() {
        LaunchedEffect(Unit) { railRequesters.getValue(page).requestFocus() }
        // Composing a page (the Add page lists every entity) takes a moment, so the page only
        // switches once the focus rests on an entry; held or quick presses glide past instead
        // of stalling the D-Pad and then jumping several entries.
        LaunchedEffect(railFocus) {
            delay(RAIL_SETTLE_MS)
            page = railFocus
        }
        // Back: end a running preview first, then go from the content to the rail, then leave.
        BackHandler {
            val service = LightBarService.instance
            when {
                service?.isPreviewing == true -> service.endPreview()
                inContent -> railRequesters.getValue(page).requestFocus()
                else -> finish()
            }
        }

        Row(
            Modifier.fillMaxSize().background(Color(0xFF0B0E11)).padding(horizontal = 40.dp, vertical = 28.dp)
        ) {
            // Coming back from the content, focus returns to the current page instead of
            // whichever entry happens to be level with it.
            Column(Modifier.width(184.dp).focusRestorer().focusGroup()) {
                Label("Couchdeck", 24.sp, Color.White, Modifier.padding(start = 14.dp, bottom = 18.dp), FontWeight.SemiBold)
                Page.entries.forEach { entry ->
                    RailEntry(entry, Modifier.focusRequester(railRequesters.getValue(entry)))
                }
            }

            Spacer(Modifier.width(28.dp))

            key(page) {
                Column(
                    Modifier.weight(1f).onFocusChanged { inContent = it.hasFocus }
                        .verticalScroll(rememberScrollState()).padding(horizontal = 4.dp)
                ) {
                    Label(page.label, 20.sp, Color.White, Modifier.padding(start = 4.dp, top = 6.dp, bottom = 8.dp), FontWeight.SemiBold)
                    when (page) {
                        Page.ITEMS -> ItemsPage()
                        Page.ADD -> AddPage()
                        Page.LOOK -> LookPage()
                        Page.REMOTE -> RemotePage()
                        Page.CONNECTION -> ConnectionPage()
                        Page.BACKUP -> BackupPage()
                        Page.HELP -> HelpPage()
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }

            val qr = pairingQr
            if (qr != null) {
                Spacer(Modifier.width(24.dp))
                Column(Modifier.width(220.dp).padding(top = 40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Image(qr, contentDescription = "Setup QR code", modifier = Modifier.size(200.dp).clip(RoundedCornerShape(16.dp)))
                    Spacer(Modifier.height(16.dp))
                    Help(
                        "Scan with your phone, or open ${pairingUrl.orEmpty()} on any device in the same network. " +
                            "There you can enter the Home Assistant address and token, rename items, " +
                            "and download or restore a backup."
                    )
                }
            }
        }
    }

    /** One entry of the navigation rail. Focusing it shows its page; OK moves into the page. */
    @Composable
    private fun RailEntry(entry: Page, modifier: Modifier) {
        var focused by remember { mutableStateOf(false) }
        val current = page == entry
        val focusManager = LocalFocusManager.current
        val scope = rememberCoroutineScope()
        val shape = RoundedCornerShape(12.dp)
        val background by animateColorAsState(
            when {
                focused -> Color.White.copy(alpha = 0.18f)
                current -> Color.White.copy(alpha = 0.08f)
                else -> Color.Transparent
            },
            tween(80), label = "rail",
        )
        Row(
            modifier
                .padding(vertical = 2.dp)
                .fillMaxWidth()
                .clip(shape)
                .background(background)
                .border(2.dp, if (focused) Color.White else Color.Transparent, shape)
                .onFocusChanged {
                    focused = it.isFocused
                    if (it.isFocused) railFocus = entry
                }
                .clickable(remember { MutableInteractionSource() }, indication = null) {
                    page = entry
                    // Let the page compose before handing it the focus.
                    scope.launch {
                        withFrameNanos {}
                        withFrameNanos {}
                        focusManager.moveFocus(FocusDirection.Right)
                    }
                }
                .padding(horizontal = 14.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Label(
                entry.label, 15.sp, Color.White.copy(alpha = if (current || focused) 1f else 0.6f), Modifier.weight(1f),
                if (current) FontWeight.Medium else FontWeight.Normal,
            )
            if (entry == Page.ITEMS && selected.isNotEmpty()) {
                Label("${selected.size}", 13.sp, Color.White.copy(alpha = 0.5f))
            }
        }
    }

    @Composable
    private fun ItemsPage() {
        if (selected.isEmpty()) Note("Nothing yet. Pick lights, switches, buttons or selects under Add items.")
        selected.forEach { ref -> key(ref.id) { ShownLight(ref) } }
        if (selected.isNotEmpty()) Note("This is the order in the overlay. To sort, press OK on the move icon, then ▲ ▼.")
    }

    /**
     * Everything Home Assistant offers, narrowed down by type and area, so a long list of lights
     * does not bury the switches. Items stay in the list after adding; OK again removes them.
     */
    @Composable
    private fun AddPage() {
        if (allLights.isEmpty()) {
            Note("The list appears once Home Assistant is connected (see Connection).")
            return
        }
        val byKind = allLights.filter { addKind == null || it.kind == addKind }
        FilterRow(
            "Type",
            listOf("All (${allLights.size})") + Kind.entries.map { kind -> "${kind.plural} (${allLights.count { it.kind == kind }})" },
            if (addKind == null) 0 else addKind!!.ordinal + 1,
        ) { addKind = if (it == 0) null else Kind.entries[it - 1] }
        if (areaOf.isNotEmpty()) {
            val areas = byKind.map { areaOf[entityOf(it.id)] ?: NO_AREA }.distinct().sortedWith(compareBy({ it == NO_AREA }, { it.lowercase() }))
            // A type change can leave the chosen area without matches; fall back to all areas then.
            if (addArea != null && addArea !in areas) addArea = null
            FilterRow(
                "Area",
                listOf("All") + areas.map { area -> "$area (${byKind.count { (areaOf[entityOf(it.id)] ?: NO_AREA) == area }})" },
                addArea?.let { areas.indexOf(it) + 1 } ?: 0,
            ) { addArea = if (it == 0) null else areas[it - 1] }
        }
        val shown = byKind.filter { addArea == null || (areaOf[entityOf(it.id)] ?: NO_AREA) == addArea }
        if (shown.isEmpty()) Note("Nothing matches these filters.")
        Spacer(Modifier.height(6.dp))
        shown.forEach { ref ->
            key(ref.id) {
                val added = selected.any { it.id == ref.id }
                val area = areaOf[entityOf(ref.id)]
                Item(
                    ref.name, if (area != null) "${ref.id}  ·  $area" else ref.id,
                    trailingIcon = if (added) R.drawable.ic_check else R.drawable.ic_add,
                    trailing = if (added) "Added" else "Add",
                ) {
                    saveLights(if (added) selected.filter { it.id != ref.id } else selected + ref)
                }
            }
        }
    }

    @Composable
    private fun LookPage() {
        PositionPicker()
        Choice("Layout", listOf("Rows", "Grid"), if (grid) 1 else 0) {
            grid = it == 1
            prefs.grid = grid
            preview()
        }
        if (grid) {
            Choice("Grid columns", GRID_COLUMNS.map { it.second }, GRID_COLUMNS.indexOfFirst { it.first == gridColumns }) {
                gridColumns = GRID_COLUMNS[it].first
                prefs.gridColumns = gridColumns
                preview()
            }
            Note(
                "Each item gets a size on the Items page: S (one cell), M (two cells), L (two by two) " +
                    "or Wide (the whole row). Tiles fill the grid in your order; a small tile moves up " +
                    "into a gap a bigger one left. Turn on Preview below to watch changes live, also while " +
                    "you change sizes on the Items page."
            )
        } else {
            Choice("Card style", CardStyle.entries.map { it.label }, cardStyle.ordinal) {
                cardStyle = CardStyle.entries[it]
                prefs.cardStyle = cardStyle
                preview()
            }
            Choice("Lights per row", PER_ROW.map { it.second }, PER_ROW.indexOfFirst { it.first == perRow }) {
                perRow = PER_ROW[it].first
                prefs.perRow = perRow
                preview()
            }
            Choice(
                "Small tiles per row", SWITCH_PER_ROW.map { it.second },
                SWITCH_PER_ROW.indexOfFirst { it.first == switchPerRow },
            ) {
                switchPerRow = SWITCH_PER_ROW[it].first
                prefs.switchPerRow = switchPerRow
                preview()
            }
            Note("Small tiles are switches, buttons and selects. With a number they get their own block below the lights.")
        }
        Choice("Size", SCALES.map { it.second }, SCALES.indexOfFirst { it.first == scale }.coerceAtLeast(0)) {
            scale = SCALES[it].first
            prefs.scale = scale
            preview()
        }
        Choice("Gap from screen edge", EDGE_GAPS.map { it.second }, EDGE_GAPS.indexOfFirst { it.first == edgeGap }) {
            edgeGap = EDGE_GAPS[it].first
            prefs.edgeGap = edgeGap
            preview()
        }
        Item(
            "Preview",
            if (serviceEnabled) "Show the overlay while you change settings here; OK again hides it"
            else "Enable the accessibility service first (Remote)",
        ) {
            LightBarService.instance?.togglePreview()
        }
    }

    @Composable
    private fun RemotePage() {
        Item(
            "Accessibility service",
            if (serviceEnabled) "Enabled" else "Off. Couchdeck needs it to see your remote button. Press OK to open settings.",
        ) { openAccessibilitySettings() }
        TriggerButtons()
        // The gesture only applies to the app's own trigger buttons.
        if (triggerKeys.isNotEmpty()) {
            Choice("Trigger gesture", Gesture.entries.map { it.label }, gesture.ordinal) {
                gesture = Gesture.entries[it]
                prefs.gesture = gesture
            }
        }
        Choice("Close when idle", AUTO_CLOSE.map { it.second }, AUTO_CLOSE.indexOfFirst { it.first == autoClose }) {
            autoClose = AUTO_CLOSE[it].first
            prefs.autoCloseSeconds = autoClose
        }
        Note("Button Mapper and similar apps can also open the overlay: broadcast ${LightBarService.ACTION_TOGGLE} or the shortcut ${getString(R.string.toggle_label)}.")
    }

    @Composable
    private fun ConnectionPage() {
        Item("Set up with your phone", status) { startPairing() }
        Note("Enter the Home Assistant address and a long-lived access token on your phone instead of typing them with the remote.")
    }

    @Composable
    private fun BackupPage() {
        Item("Back up or restore with your phone", backupStatus.ifEmpty { "Download your settings as a file, or upload one" }) { startPairing() }
        Note(
            "The backup holds the connection, items with their names, layout and remote buttons. " +
                "The access token is only included if you choose so on the phone page."
        )
    }

    /**
     * A filter with options side by side, like [Choice], but scrolling sideways when there are
     * more options than fit (e.g. many areas).
     */
    @Composable
    private fun FilterRow(title: String, options: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit) {
        val shape = RoundedCornerShape(16.dp)
        Row(
            modifier = Modifier
                .padding(vertical = 4.dp)
                .fillMaxWidth()
                .clip(shape)
                .background(Color.White.copy(alpha = 0.06f))
                .padding(start = 20.dp, end = 10.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Label(title, 15.sp, Color.White, Modifier.width(64.dp), FontWeight.Medium)
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                options.forEachIndexed { index, option -> Segment(option, index == selectedIndex) { onSelect(index) } }
            }
        }
    }

    /**
     * One selected entity with its own buttons: sort, update rate (lights only), rename, remove.
     * The buttons are icons; the focused one shows its label.
     */
    @Composable
    private fun ShownLight(ref: LightRef) {
        val isGrabbed = grabbed == ref.id
        val shape = RoundedCornerShape(16.dp)
        Row(
            modifier = Modifier
                .padding(vertical = 4.dp)
                .fillMaxWidth()
                .clip(shape)
                .background(Color.White.copy(alpha = if (isGrabbed) 0.16f else 0.06f))
                .border(2.dp, if (isGrabbed) Color.White else Color.Transparent, shape)
                .padding(start = 20.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val rate = UPDATE_RATES.firstOrNull { it.first == ref.intervalMs } ?: UPDATE_RATES[0]
            Column(Modifier.weight(1f)) {
                if (renaming == ref.id) {
                    RenameField(ref)
                } else {
                    Label(ref.name, 16.sp, Color.White, weight = FontWeight.Medium)
                }
                Label(
                    listOfNotNull(
                        ref.id,
                        "Updates: ${rate.second}".takeIf { ref.kind == Kind.LIGHT },
                        "Size: ${ref.tileSize.label}".takeIf { grid },
                    ).joinToString("  ·  "),
                    12.sp, Color.White.copy(alpha = 0.6f),
                )
            }
            IconAction(
                R.drawable.ic_move,
                if (isGrabbed) "▲ ▼ to move, OK to drop" else "Move",
                onClick = { grabbed = if (isGrabbed) null else ref.id },
                highlighted = isGrabbed,
                onFocusLost = { if (grabbed == ref.id) grabbed = null },
                onPreviewKey = { key, down ->
                    // While picked up, Up/Down carry the light through the list instead of moving focus.
                    when {
                        !isGrabbed -> false
                        key == Key.DirectionUp || key == Key.DirectionDown -> {
                            if (down) moveLight(ref.id, if (key == Key.DirectionUp) -1 else 1)
                            true
                        }
                        key == Key.DirectionLeft || key == Key.DirectionRight -> true
                        key == Key.Back -> {
                            if (!down) grabbed = null
                            true
                        }
                        else -> false
                    }
                },
            )
            // Switches and buttons send a single command per press, so there is nothing to throttle.
            if (ref.kind == Kind.LIGHT) {
                IconAction(R.drawable.ic_schedule, "Updates: ${rate.second}", onClick = { cycleRate(ref) })
            }
            // Sizes only matter in the grid layout.
            if (grid) {
                IconAction(R.drawable.ic_size, "Size: ${ref.tileSize.label}", onClick = { cycleSize(ref) })
            }
            val renameFocus = remember { FocusRequester() }
            LaunchedEffect(refocus) {
                if (refocus == ref.id) {
                    refocus = null
                    runCatching { renameFocus.requestFocus() }
                }
            }
            IconAction(
                R.drawable.ic_edit, "Rename",
                onClick = { renaming = ref.id },
                modifier = Modifier.focusRequester(renameFocus),
            )
            IconAction(R.drawable.ic_delete, "Remove", onClick = {
                // Keep the focus in the list: move it to the neighbour of the removed item.
                val index = selected.indexOfFirst { it.id == ref.id }
                refocus = (selected.getOrNull(index + 1) ?: selected.getOrNull(index - 1))?.id
                saveLights(selected.filter { it.id != ref.id })
            })
        }
    }

    /**
     * Inline editor for a tile name, opened by Rename. The whole name starts selected, so typing
     * replaces it. Done on the keyboard (or moving away) saves, Back cancels, and an empty name
     * goes back to the name from Home Assistant.
     */
    @Composable
    private fun RenameField(ref: LightRef) {
        var text by remember { mutableStateOf(TextFieldValue(ref.name, TextRange(0, ref.name.length))) }
        val focus = remember { FocusRequester() }
        // Focus callbacks also fire while the field is being removed; act only once.
        var finished by remember { mutableStateOf(false) }
        var hadFocus by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { focus.requestFocus() }

        fun close(save: Boolean) {
            if (finished) return
            finished = true
            if (save) {
                val name = text.text.trim().take(24)
                    .ifEmpty { allLights.firstOrNull { it.id == ref.id }?.name ?: ref.id }
                saveLights(selected.map { if (it.id == ref.id) it.copy(name = name) else it })
            }
            renaming = null
            refocus = ref.id
        }

        val shape = RoundedCornerShape(8.dp)
        BasicTextField(
            value = text,
            onValueChange = { text = it },
            singleLine = true,
            textStyle = TextStyle(color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Medium),
            cursorBrush = SolidColor(Color.White),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { close(save = true) }),
            modifier = Modifier
                .fillMaxWidth()
                .focusRequester(focus)
                .onFocusChanged {
                    if (it.isFocused) hadFocus = true else if (hadFocus) close(save = true)
                }
                .onPreviewKeyEvent { event ->
                    if (event.pressedKey != Key.Back) return@onPreviewKeyEvent false
                    if (event.type == KeyEventType.KeyUp) close(save = false)
                    true
                }
                .clip(shape)
                .background(Color.White.copy(alpha = 0.12f))
                .border(2.dp, Color.White, shape)
                .padding(horizontal = 8.dp, vertical = 3.dp),
        )
    }

    /** A button that shows only its icon, and slides out its label while focused or [highlighted]. */
    @Composable
    private fun IconAction(
        icon: Int,
        label: String,
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        highlighted: Boolean = false,
        onFocusLost: () -> Unit = {},
        onPreviewKey: ((key: Key, down: Boolean) -> Boolean)? = null,
    ) {
        var focused by remember { mutableStateOf(false) }
        Pressable(
            onClick, modifier, radius = 12.dp, highlighted = highlighted,
            onFocusChanged = { focused = it }, onFocusLost = onFocusLost, onPreviewKey = onPreviewKey,
        ) {
            Icon(icon)
            AnimatedVisibility(
                visible = focused || highlighted,
                enter = expandHorizontally(tween(140)) + fadeIn(tween(140)),
                exit = shrinkHorizontally(tween(120)) + fadeOut(tween(100)),
            ) {
                Label(label, 13.sp, Color.White, Modifier.padding(start = 6.dp))
            }
        }
    }

    /** The remote buttons that open the overlay: one removable chip per button, plus Add. */
    @Composable
    private fun TriggerButtons() {
        val shape = RoundedCornerShape(16.dp)
        Row(
            modifier = Modifier
                .padding(vertical = 4.dp)
                .fillMaxWidth()
                .clip(shape)
                .background(Color.White.copy(alpha = 0.06f))
                .padding(start = 20.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Label("Trigger buttons", 16.sp, Color.White, weight = FontWeight.Medium)
                Label(
                    when {
                        capturing -> captureHint
                        triggerKeys.isEmpty() -> "None yet. Add the remote button that should open the overlay."
                        else -> "Any of these opens the overlay. OK on a button removes it."
                    },
                    12.sp, Color.White.copy(alpha = 0.6f),
                )
            }
            triggerKeys.toList().forEach { code ->
                key(code) {
                    Pressable(onClick = { removeTrigger(code) }, radius = 12.dp) {
                        Label(KeyEvent.keyCodeToString(code).removePrefix("KEYCODE_"), 13.sp, Color.White)
                        Spacer(Modifier.width(6.dp))
                        Icon(R.drawable.ic_delete)
                    }
                }
            }
            Pressable(onClick = { startCapture() }, radius = 12.dp, highlighted = capturing) {
                Icon(R.drawable.ic_add)
                Label("Add", 13.sp, Color.White, Modifier.padding(start = 6.dp))
            }
        }
    }

    /**
     * Picks one of the eight places the panel can sit, on a small picture of the screen:
     * the D-Pad moves between the dots, OK picks one.
     */
    @Composable
    private fun PositionPicker() {
        val shape = RoundedCornerShape(16.dp)
        Row(
            modifier = Modifier
                .padding(vertical = 4.dp)
                .fillMaxWidth()
                .clip(shape)
                .background(Color.White.copy(alpha = 0.06f))
                .padding(start = 20.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Label("Position", 16.sp, Color.White, weight = FontWeight.Medium)
                Label(anchor.label, 12.sp, Color.White.copy(alpha = 0.6f))
            }
            val screen = RoundedCornerShape(10.dp)
            Column(Modifier.border(1.dp, Color.White.copy(alpha = 0.35f), screen).padding(3.dp)) {
                for (row in 0..2) {
                    Row {
                        for (col in 0..2) {
                            val spot = Anchor.entries.firstOrNull { it.col == col && it.row == row }
                            if (spot == null) {
                                Spacer(Modifier.size(width = 44.dp, height = 26.dp))
                                continue
                            }
                            val picked = spot == anchor
                            var focused by remember { mutableStateOf(false) }
                            val outline by animateColorAsState(
                                if (focused) Color.White else Color.Transparent, tween(60), label = "outline",
                            )
                            Row(
                                Modifier
                                    .size(width = 44.dp, height = 26.dp)
                                    .border(2.dp, outline, RoundedCornerShape(8.dp))
                                    .onFocusChanged { focused = it.isFocused }
                                    .clickable(remember { MutableInteractionSource() }, indication = null) {
                                        anchor = spot
                                        prefs.anchor = spot
                                        preview()
                                    },
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Spacer(
                                    Modifier
                                        .size(width = if (picked) 22.dp else 10.dp, height = if (picked) 12.dp else 6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(Color.White.copy(alpha = if (picked) 1f else 0.35f))
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * A setting with a few fixed options, shown side by side like radio buttons.
     * Left/Right moves between them, OK picks one; the picked option is filled white.
     */
    @Composable
    private fun Choice(title: String, options: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit) {
        val shape = RoundedCornerShape(16.dp)
        Row(
            modifier = Modifier
                .padding(vertical = 4.dp)
                .fillMaxWidth()
                .clip(shape)
                .background(Color.White.copy(alpha = 0.06f))
                .padding(start = 20.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Label(title, 16.sp, Color.White, Modifier.weight(1f), FontWeight.Medium)
            options.forEachIndexed { index, option -> Segment(option, index == selectedIndex) { onSelect(index) } }
        }
    }

    /** One option of a [Choice] or [FilterRow]; the picked one is filled white. */
    @Composable
    private fun Segment(text: String, picked: Boolean, onClick: () -> Unit) {
        var focused by remember { mutableStateOf(false) }
        val background by animateColorAsState(
            when {
                picked -> Color.White
                focused -> Color.White.copy(alpha = 0.18f)
                else -> Color.Transparent
            },
            tween(100), label = "segment",
        )
        val outline by animateColorAsState(if (focused) Color.White else Color.Transparent, tween(60), label = "outline")
        val segment = RoundedCornerShape(12.dp)
        Row(
            Modifier
                // The outline sits outside the fill so it stays visible on the white, picked option.
                .border(2.dp, outline, RoundedCornerShape(15.dp))
                .padding(3.dp)
                .clip(segment)
                .background(background)
                .onFocusChanged { focused = it.isFocused }
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
                .padding(horizontal = 14.dp, vertical = 7.dp)
        ) {
            Label(text, 13.sp, if (picked) Ink else Color.White, weight = FontWeight.Medium)
        }
    }

    @Composable
    private fun Section(title: String) {
        Label(
            title.uppercase(), 12.sp, Color.White.copy(alpha = 0.55f),
            Modifier.padding(top = 22.dp, bottom = 6.dp, start = 4.dp), FontWeight.Medium,
        )
    }

    @Composable
    private fun Note(text: String) {
        Label(text, 13.sp, Color.White.copy(alpha = 0.6f), Modifier.padding(start = 4.dp, top = 4.dp, bottom = 4.dp))
    }

    @Composable
    private fun HelpPage() {
        // Plain text takes no focus, so the remote could not scroll it. Every paragraph is a
        // focus stop instead; moving onto one scrolls it into view.
        // The text alternates heading and body paragraphs.
        HELP_TEXT.split("\n\n").chunked(2).forEach { (heading, body) ->
            var focused by remember { mutableStateOf(false) }
            val shape = RoundedCornerShape(12.dp)
            Column(
                Modifier
                    .padding(vertical = 2.dp)
                    .fillMaxWidth()
                    .clip(shape)
                    .background(if (focused) Color.White.copy(alpha = 0.08f) else Color.Transparent)
                    .border(2.dp, if (focused) Color.White.copy(alpha = 0.5f) else Color.Transparent, shape)
                    .onFocusChanged { focused = it.isFocused }
                    .focusable()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                Label(heading, 15.sp, Color.White, Modifier.padding(bottom = 4.dp), FontWeight.Medium)
                Help(body)
            }
        }
    }

    @Composable
    private fun Help(text: String) {
        BasicText(text, style = TextStyle(color = Color.White.copy(alpha = 0.65f), fontSize = 13.sp, lineHeight = 19.sp))
    }

    @Composable
    private fun Icon(id: Int) {
        Image(painterResource(id), contentDescription = null, modifier = Modifier.size(18.dp), colorFilter = ColorFilter.tint(Color.White))
    }

    /** A full-width row that does one thing when OK is pressed. */
    @Composable
    private fun Item(
        title: String,
        subtitle: String,
        modifier: Modifier = Modifier,
        trailing: String = "",
        trailingIcon: Int? = null,
        onClick: () -> Unit,
    ) {
        Pressable(onClick, modifier.padding(vertical = 4.dp).fillMaxWidth(), horizontal = 20.dp, vertical = 11.dp) {
            Column(Modifier.weight(1f)) {
                Label(title, 16.sp, Color.White, weight = FontWeight.Medium)
                if (subtitle.isNotEmpty()) Label(subtitle, 12.sp, Color.White.copy(alpha = 0.6f))
            }
            if (trailingIcon != null) Icon(trailingIcon)
            if (trailing.isNotEmpty()) Label(trailing, 14.sp, Color.White, Modifier.padding(start = 6.dp), FontWeight.Medium)
        }
    }

    /**
     * Anything focusable. Focus is shown by a white outline and a lighter background;
     * the text keeps its colour so moving around does not flicker.
     */
    @Composable
    private fun Pressable(
        onClick: () -> Unit,
        modifier: Modifier = Modifier,
        radius: Dp = 16.dp,
        horizontal: Dp = 12.dp,
        vertical: Dp = 9.dp,
        highlighted: Boolean = false,
        onFocusLost: () -> Unit = {},
        onFocusChanged: (Boolean) -> Unit = {},
        onPreviewKey: ((key: Key, down: Boolean) -> Boolean)? = null,
        content: @Composable RowScope.() -> Unit,
    ) {
        var focused by remember { mutableStateOf(false) }
        val background by animateColorAsState(
            Color.White.copy(alpha = if (highlighted) 0.34f else if (focused) 0.18f else 0.07f), tween(60), label = "bg",
        )
        val outline by animateColorAsState(if (focused) Color.White else Color.Transparent, tween(60), label = "outline")
        val shape = RoundedCornerShape(radius)
        Row(
            modifier = modifier
                .clip(shape)
                .background(background)
                .border(2.dp, outline, shape)
                .onFocusChanged {
                    if (focused && !it.isFocused) onFocusLost()
                    focused = it.isFocused
                    onFocusChanged(it.isFocused)
                }
                .onPreviewKeyEvent { event ->
                    onPreviewKey?.invoke(event.pressedKey, event.type == KeyEventType.KeyDown) ?: false
                }
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onClick)
                .padding(horizontal = horizontal, vertical = vertical),
            verticalAlignment = Alignment.CenterVertically,
            content = content,
        )
    }
}

/** Pages of the settings screen, in rail order. */
private enum class Page(val label: String) {
    ITEMS("Items"), ADD("Add items"), LOOK("Look"), REMOTE("Remote"),
    CONNECTION("Connection"), BACKUP("Backup"), HELP("Help"),
}

/** Area filter bucket for entities that are in no area. */
private const val NO_AREA = "No area"

private val Kind.plural: String
    get() = when (this) {
        Kind.LIGHT -> "Lights"
        Kind.TOGGLE -> "Switches"
        Kind.ACTION -> "Buttons"
        Kind.SELECT -> "Selects"
    }

private const val HELP_TEXT =
    "In the overlay\n\n" +
        "D-Pad: choose a tile\n" +
        "Left / Right with 1 light per row: brightness\n" +
        "OK on a light: adjust it\n" +
        "OK on a switch: on / off\n" +
        "OK on a button, script or scene: run it\n" +
        "OK on a select: choose with Left / Right, OK applies, Back cancels\n" +
        "Hold OK: on / off\n\n" +
        "While adjusting a light\n\n" +
        "Left / Right: tap for 1 %, hold to sweep\n" +
        "Up / Down: brightness or warmth\n" +
        "OK or Back: done\n\n" +
        "Grid layout\n\n" +
        "With Look → Layout → Grid, every item gets a size (S, M, L, Wide) with the size " +
        "button on the Items page. The D-Pad moves to the nearest tile in that direction. " +
        "On a Wide light, Left / Right change the brightness right away.\n\n" +
        "Names\n\n" +
        "The pencil next to an item renames it for the overlay only. " +
        "Clear the name to get the Home Assistant name back.\n\n" +
        "Updates\n\n" +
        "Live suits normal lights. For devices that cannot take frequent changes, " +
        "pick After …: the value is sent once it has rested that long, or earlier " +
        "when you confirm with OK or close the overlay, but never sooner than that " +
        "time after the previous command."
