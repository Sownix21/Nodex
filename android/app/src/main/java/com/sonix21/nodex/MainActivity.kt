package com.sonix21.nodex

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    private val store
        get() = (application as NodexApp).sessions

    override fun onStart() {
        super.onStart()
        store.foreground = true
    }

    override fun onStop() {
        store.foreground = false
        super.onStop()
    }

    override fun onDestroy() {
        if (isFinishing && !store.keepAlive) store.links.keys.toList().forEach(store::close)
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle =
                androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle =
                androidx.activity.SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val vault = Vault(this)
        setContent {
            MaterialTheme(
                shapes =
                    Shapes(
                        extraSmall = RoundedCornerShape(12.dp),
                        small = RoundedCornerShape(16.dp),
                        medium = RoundedCornerShape(20.dp),
                        large = RoundedCornerShape(26.dp),
                        extraLarge = RoundedCornerShape(32.dp),
                    ),
                colorScheme =
                    darkColorScheme(
                        primary = Mint,
                        secondary = Iris,
                        background = Ink,
                        surface = Color(0xff142730),
                        surfaceContainerHigh = Color(0xff1d313b),
                        onSurface = Paper,
                        onPrimary = Ink,
                    ),
            ) {
                Workspace(vault, store)
            }
        }
    }
}

private enum class Page(val label: String, val icon: Mark) {
    Overview("Overview", Mark.SpaceDashboard),
    Terminal("Terminal", Mark.Terminal),
    Files("Files", Mark.FolderOpen),
    Tools("Tools", Mark.GridView),
}

@Composable
private fun Workspace(vault: Vault, store: SessionStore) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("workspace", 0) }
    var data by remember { mutableStateOf<Vault.Inventory?>(null) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var tab by rememberSaveable { mutableStateOf(Page.Overview) }
    var tool by rememberSaveable { mutableStateOf<Tool?>(null) }
    var editing by remember { mutableStateOf<Host?>(null) }
    var removing by remember { mutableStateOf<Host?>(null) }
    var settings by remember { mutableStateOf(false) }
    var alerts by remember { mutableStateOf(false) }
    var broadcast by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var privacy by remember { mutableStateOf(prefs.getBoolean("privacy", false)) }
    var drawer by rememberSaveable { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var container by remember { mutableStateOf("") }
    val host = data?.hosts?.firstOrNull { it.id == selectedId }
    val link = store.links[selectedId]
    val session = link?.session
    fun save(next: Vault.Inventory): Boolean =
        try {
            vault.write(next)
            data = next
            true
        } catch (e: Exception) {
            message = e.message.orEmpty()
            false
        }
    fun retain() {
        if (store.keepAlive)
            runCatching { SessionService.retain(context, true) }
                .onFailure { message = it.message.orEmpty() }
    }
    fun select(h: Host) {
        drawer = false
        selectedId = h.id
        tab = Page.Overview
        tool = null
        container = ""
        store.open(h, data?.pins?.get(h.endpoint))
        retain()
    }
    fun fleet() {
        drawer = false
        selectedId = null
        tool = null
        tab = Page.Overview
        container = ""
    }
    LaunchedEffect(Unit) {
        store.keepAlive = prefs.getBoolean("keepAlive", false)
        store.tmux = prefs.getBoolean("tmux", false)
        store.pollSeconds = prefs.getInt("poll", 5)
        store.threshold = prefs.getInt("threshold", 90)
        try {
            val loaded = withContext(Dispatchers.IO) { vault.read() }
            data = loaded
            loaded.hosts
                .firstOrNull { it.id == selectedId }
                ?.let { store.open(it, loaded.pins[it.endpoint]) }
        } catch (e: Exception) {
            message = "Could not open encrypted inventory: " + e.message
        }
    }
    BackHandler(host != null) {
        if (tab != Page.Overview) {
            tool = null
            tab = Page.Overview
        } else fleet()
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        Ambient()
        val wide = maxWidth >= 760.dp
        Row(Modifier.fillMaxSize().safeDrawingPadding().imePadding()) {
            if (wide && data != null)
                HostRail(
                    data!!.hosts,
                    store,
                    host?.id,
                    privacy,
                    ::fleet,
                    ::select,
                    { editing = Host() },
                    { settings = true },
                    { broadcast = true },
                )
            Column(
                Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth()
                        .padding(top = 8.dp)
                        .glassShell(RoundedCornerShape(24.dp))
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!wide)
                        IconButton(onClick = { drawer = true }) {
                            Glyph(Mark.PanelLeft, "Open sidebar", Muted)
                        }
                    else if (host != null)
                        IconButton(onClick = { fleet() }) { Glyph(Mark.ArrowBack, "Back to fleet") }
                    Column(Modifier.weight(1f)) {
                        if (host == null && wide) {
                            SectionTitle(
                                "Fleet overview",
                                "${store.links.values.count { it.session != null }} of ${data?.hosts?.size ?: 0} servers online",
                            )
                        } else if (host == null) Brand()
                        else {
                            Text(
                                host.name,
                                fontSize = 21.sp,
                                color = Paper,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                            )
                            Mono(if (privacy) "SSH host" else "${host.user}@${host.endpoint}")
                        }
                    }
                    IconButton(onClick = { alerts = true }) {
                        BadgedBox(
                            badge = {
                                if (store.alerts.isNotEmpty())
                                    Badge { Text(store.alerts.size.toString()) }
                            }
                        ) {
                            Glyph(Mark.Notifications, "Alerts", Muted)
                        }
                    }
                    Box {
                        IconButton(onClick = { menu = true }) {
                            Glyph(Mark.MoreHoriz, "Workspace menu", Muted)
                        }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(
                                { Text("Workspace settings") },
                                {
                                    menu = false
                                    settings = true
                                },
                            )
                            if (data != null)
                                DropdownMenuItem(
                                    { Text("Broadcast command") },
                                    {
                                        menu = false
                                        broadcast = true
                                    },
                                )
                            if (host != null) {
                                DropdownMenuItem(
                                    { Text("Edit host") },
                                    {
                                        menu = false
                                        editing = host
                                    },
                                )
                                DropdownMenuItem(
                                    { Text("Disconnect") },
                                    {
                                        menu = false
                                        store.close(host.id)
                                        fleet()
                                    },
                                )
                            }
                        }
                    }
                }
                if (message.isNotBlank())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(message, Modifier.weight(1f), color = Iris)
                        TextButton(onClick = { message = "" }) { Text("Dismiss") }
                    }
                if (host == null) {
                    if (data == null) {
                        if (message.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
                    } else
                        Column(Modifier.weight(1f)) {
                            FleetList(
                                data!!.hosts,
                                store,
                                privacy,
                                !wide,
                                ::select,
                                { editing = it },
                                { removing = it },
                                { editing = Host() },
                            )
                        }
                } else {
                    val status = link?.status ?: "Connecting"
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        DotStatus(status)
                        if (host.group.isNotBlank()) Mono(host.group)
                        if (container.isNotBlank() && tab == Page.Terminal)
                            TextButton(onClick = { container = "" }) { Text("Exit container") }
                    }
                    if (session == null)
                        Glass {
                            if (status in listOf("Connecting", "Reconnecting"))
                                LinearProgressIndicator(Modifier.fillMaxWidth(), color = Mint)
                            Text(link?.error?.takeIf { it.isNotBlank() } ?: status, color = Paper)
                            if (status == "Offline")
                                TextButton(
                                    onClick = { store.open(host, data!!.pins[host.endpoint], true) }
                                ) {
                                    Text("Reconnect")
                                }
                        }
                    if (session != null) {
                        key(session) {
                            val panelScope = rememberCoroutineScope()
                            val reports = remember {
                                mutableMapOf<Pair<Tool, Int>, PanelSnapshot<ToolReport>>()
                            }
                            var directory by remember { mutableStateOf(".") }
                            val files =
                                remember(directory) {
                                    PanelSnapshot<Pair<String, List<RemoteEntry>>>()
                                }
                            val pager =
                                rememberPagerState(
                                    initialPage =
                                        sections.indexOf(Section(tab, tool)).coerceAtLeast(0)
                                ) {
                                    sections.size
                                }
                            fun show(section: Section) {
                                val index = sections.indexOf(section)
                                panelScope.launch {
                                    if (kotlin.math.abs(pager.currentPage - index) > 1)
                                        pager.scrollToPage(index)
                                    else
                                        pager.animateScrollToPage(index, animationSpec = tween(185))
                                }
                            }
                            LaunchedEffect(pager.settledPage) {
                                val section = sections[pager.settledPage]
                                tab = section.page
                                tool = section.tool
                            }
                            val current = sections[pager.currentPage]
                            BackHandler(pager.currentPage != 0 && !drawer) {
                                show(Section(Page.Overview))
                            }
                            SectionTabs(current.page, current.tool) { page, section ->
                                show(Section(page, section))
                            }
                            var terminalOpened by remember { mutableStateOf(false) }
                            val terminalVisible = current.page == Page.Terminal
                            SideEffect { if (terminalVisible) terminalOpened = true }
                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                val terminal =
                                    if (terminalOpened || terminalVisible)
                                        rememberTerminalPane(
                                            session,
                                            terminalVisible,
                                            container,
                                            store.tmux,
                                            metrics = { link.samples.lastOrNull() },
                                        )
                                    else null
                                HorizontalPager(
                                    state = pager,
                                    modifier = Modifier.fillMaxSize(),
                                    verticalAlignment = Alignment.Top,
                                ) { index ->
                                    val (page, task) = sections[index]
                                    when (page) {
                                        Page.Overview ->
                                            Overview(
                                                link,
                                                { show(Section(Page.Terminal)) },
                                                { show(Section(Page.Files)) },
                                            )
                                        Page.Files ->
                                            FilesPane(
                                                session,
                                                directory,
                                                { directory = it },
                                                files,
                                                panelScope,
                                            )
                                        Page.Tools ->
                                            if (task != null)
                                                Column {
                                                    if (task == Tool.Commands)
                                                        CommandPane(session, vault)
                                                    else
                                                        Operations(
                                                            session,
                                                            task,
                                                            host,
                                                            reports,
                                                            panelScope,
                                                        ) { id ->
                                                            container = id
                                                            show(Section(Page.Terminal))
                                                        }
                                                }
                                        Page.Terminal -> terminal?.invoke()
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        val drawerVisible = !wide && drawer && data != null
        BackHandler(drawerVisible) { drawer = false }
        androidx.compose.animation.AnimatedVisibility(
            visible = drawerVisible,
            enter = fadeIn(tween(165)),
            exit = fadeOut(tween(135)),
        ) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = .46f)).clickable(
                    interactionSource = null,
                    indication = null,
                ) {
                    drawer = false
                }
            )
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = drawerVisible,
            enter =
                slideInHorizontally(tween(215, easing = FastOutSlowInEasing)) { -it } +
                    fadeIn(tween(105)),
            exit =
                slideOutHorizontally(tween(155, easing = FastOutLinearInEasing)) { -it } +
                    fadeOut(tween(135)),
        ) {
            Box(
                Modifier.safeDrawingPadding()
                    .padding(start = 8.dp, top = 8.dp, bottom = 8.dp)
                    .clip(RoundedCornerShape(28.dp))
                    .background(Ink)
            ) {
                HostRail(
                    data?.hosts.orEmpty(),
                    store,
                    host?.id,
                    privacy,
                    ::fleet,
                    ::select,
                    {
                        drawer = false
                        editing = Host()
                    },
                    {
                        drawer = false
                        settings = true
                    },
                    {
                        drawer = false
                        broadcast = true
                    },
                )
            }
        }
    }
    editing?.let { h ->
        HostEditor(h, { editing = null }) { updated ->
            val inv = data ?: return@HostEditor
            if (
                save(
                    inv.copy(
                        hosts =
                            if (inv.hosts.any { it.id == updated.id })
                                inv.hosts.map { if (it.id == updated.id) updated else it }
                            else inv.hosts + updated
                    )
                )
            ) {
                if (store.links[updated.id] != null)
                    store.open(updated, inv.pins[updated.endpoint], true)
                editing = null
            }
        }
    }
    removing?.let { h ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("Remove " + h.name + "?") },
            text = { Text("Remove the saved host and close its connection on this device.") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val inv = data!!
                        if (save(inv.copy(hosts = inv.hosts.filterNot { it.id == h.id }))) {
                            store.close(h.id)
                            if (selectedId == h.id) fleet()
                            removing = null
                        }
                    }
                ) {
                    Text("Remove")
                }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text("Cancel") } },
        )
    }
    link?.review?.let { identity ->
        AlertDialog(
            onDismissRequest = {
                store.close(link.host.id)
                fleet()
            },
            title = { Text(if (identity.changed) "Host key changed" else "Verify host key") },
            text = {
                Column {
                    Text("Compare this fingerprint with the VPS console.")
                    SelectionContainer { Mono(identity.fingerprint, Mint) }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        val inv = data!!
                        if (
                            save(inv.copy(pins = inv.pins + (link.host.endpoint to identity.line)))
                        ) {
                            store.open(link.host, identity.line, true)
                            retain()
                        }
                    }
                ) {
                    Text("Verified · connect")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        store.close(link.host.id)
                        fleet()
                    }
                ) {
                    Text("Cancel")
                }
            },
        )
    }
    if (alerts)
        AlertDialog(
            onDismissRequest = { alerts = false },
            title = { Text("Fleet alerts") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (store.alerts.isEmpty())
                        Text(
                            "Connection changes and resource alerts from active hosts appear here.",
                            color = Muted,
                        )
                    store.alerts.forEach {
                        Text(it, Modifier.padding(vertical = 5.dp), fontSize = 13.sp)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { alerts = false }) { Text("Done") } },
        )
    if (settings && data != null)
        WorkspaceSettings(
            data!!,
            store,
            privacy,
            {
                privacy = it
                prefs.edit().putBoolean("privacy", it).apply()
            },
            { next -> save(next) },
            { settings = false },
        )
    if (broadcast) BroadcastPane(store, { broadcast = false })
}

@Composable
private fun Brand() {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            painterResource(R.drawable.nodex_brand),
            null,
            Modifier.size(36.dp),
            tint = Color.Unspecified,
        )
        Column {
            Text(
                "Nodex",
                color = Paper,
                fontWeight = FontWeight.Bold,
                fontSize = 21.sp,
                lineHeight = 23.sp,
                letterSpacing = (-.7).sp,
            )
            Text("SSH workspace", color = Muted, fontSize = 11.sp, lineHeight = 14.sp)
        }
    }
}

@Composable
private fun FleetSummary(count: Int, store: SessionStore) {
    val online = store.links.values.filter { it.session != null }
    val samples = online.mapNotNull { it.samples.lastOrNull() }
    fun mean(values: List<Float>) = pct(values.takeIf { it.isNotEmpty() }?.average()?.toFloat())
    val metrics =
        listOf(
            Triple("Total servers", count.toString(), Mark.Dns),
            Triple("Online", online.size.toString() + " / " + count, Mark.Wifi),
            Triple("Average CPU", mean(samples.mapNotNull { it.cpu }), Mark.Memory),
            Triple("Average RAM", mean(samples.mapNotNull { it.ram }), Mark.PieChartOutline),
        )
    BoxWithConstraints {
        if (maxWidth < 520.dp) {
            FleetInstrument(count, online.size, metrics[2].second, metrics[3].second)
            return@BoxWithConstraints
        }
        val perRow = 4
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            metrics.chunked(perRow).forEach { row ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    row.forEach { (label, value, icon) ->
                        Glass(Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Glyph(
                                    icon,
                                    null,
                                    when (icon) {
                                        Mark.Memory -> Color(BuildConfig.CPU)
                                        Mark.PieChartOutline -> Color(BuildConfig.RAM)
                                        else -> Mint
                                    },
                                    16.dp,
                                )
                                Text(label, color = Muted, fontSize = 12.sp)
                            }
                            Text(
                                value,
                                color =
                                    when (icon) {
                                        Mark.Memory -> Color(BuildConfig.CPU)
                                        Mark.PieChartOutline -> Color(BuildConfig.RAM)
                                        Mark.Wifi -> Color(BuildConfig.RX)
                                        else -> Paper
                                    },
                                fontSize = 25.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FleetInstrument(total: Int, online: Int, cpu: String, ram: String) {
    Column(
        Modifier.fillMaxWidth()
            .glassShell(RoundedCornerShape(30.dp))
            .background(
                Brush.linearGradient(
                    listOf(Mint.copy(alpha = .085f), Color.Transparent, Iris.copy(alpha = .06f))
                )
            )
            .padding(horizontal = 19.dp, vertical = 15.dp),
        verticalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(13.dp),
        ) {
            val progress =
                animateFloatAsState(
                    if (total > 0) online.toFloat() / total else 0f,
                    tween(220),
                    label = "Online hosts",
                )
            Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                Canvas(Modifier.fillMaxSize().padding(3.dp)) {
                    val stroke =
                        androidx.compose.ui.graphics.drawscope.Stroke(
                            3.dp.toPx(),
                            cap = StrokeCap.Round,
                        )
                    drawCircle(Mint.copy(alpha = .12f), style = stroke)
                    if (progress.value > 0f)
                        drawArc(Mint, -90f, 360f * progress.value, false, style = stroke)
                }
                Glyph(Mark.Dns, null, Mint, 23.dp)
            }
            Column(Modifier.weight(1f)) {
                Text("Total servers", color = Muted, fontSize = 12.sp)
                Text(
                    total.toString(),
                    color = Paper,
                    fontSize = 31.sp,
                    lineHeight = 34.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Row(
                Modifier.clip(CircleShape)
                    .background(Mint.copy(alpha = .1f))
                    .padding(horizontal = 11.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Box(Modifier.size(6.dp).background(if (online > 0) Mint else Muted, CircleShape))
                Text(
                    "$online online",
                    color = Mint,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
            }
        }
        HorizontalDivider(color = Rim)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            listOf(
                    Triple("Average CPU", cpu, Color(BuildConfig.CPU)),
                    Triple("Average RAM", ram, Color(BuildConfig.RAM)),
                )
                .forEach { (label, value, tint) ->
                    Row(
                        Modifier.weight(1f),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                    ) {
                        Box(
                            Modifier.width(3.dp)
                                .height(25.dp)
                                .background(tint.copy(alpha = .8f), CircleShape)
                        )
                        Column {
                            Text(label, color = Muted, fontSize = 11.sp)
                            Text(
                                value,
                                color = Paper,
                                fontSize = 17.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }
                    }
                }
        }
    }
}

@Composable
private fun HostRail(
    hosts: List<Host>,
    store: SessionStore,
    selected: String?,
    privacy: Boolean,
    fleet: () -> Unit,
    select: (Host) -> Unit,
    add: () -> Unit,
    settings: () -> Unit,
    broadcast: () -> Unit,
) {
    Column(
        Modifier.width(254.dp)
            .fillMaxHeight()
            .background(
                Brush.verticalGradient(
                    listOf(Color(BuildConfig.RAIL_TOP), Color(BuildConfig.RAIL_BOTTOM))
                )
            )
            .glassShell(RoundedCornerShape(28.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Brand()
        HorizontalDivider(color = Rim)
        RailEntry(Mark.GridView, "Fleet overview", selected == null, fleet)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Servers", Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = Muted)
            IconButton(onClick = add) { Glyph(Mark.Add, "Add host") }
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            hosts
                .groupBy { it.group }
                .forEach { (group, members) ->
                    if (group.isNotBlank()) item { Mono(group) }
                    items(members, key = { it.id }) { h ->
                        RailEntry(
                            Mark.Dns,
                            h.name,
                            h.id == selected,
                            { select(h) },
                            if (privacy) null else h.endpoint,
                            store.links[h.id]?.session != null,
                        )
                    }
                }
        }
        HorizontalDivider(color = Rim)
        RailEntry(Mark.Terminal, "Broadcast command", false, broadcast)
        RailEntry(Mark.Settings, "Workspace settings", false, settings)
    }
}

@Composable
private fun RailEntry(
    icon: Mark,
    label: String,
    active: Boolean,
    action: () -> Unit,
    detail: String? = null,
    online: Boolean = false,
) {
    val shape = RoundedCornerShape(12.dp)
    Row(
        Modifier.fillMaxWidth()
            .clip(shape)
            .background(if (active) Mint.copy(alpha = .12f) else Color.Transparent)
            .clickable(onClick = action)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        Glyph(icon, null, if (active) Mint else Muted, 18.dp)
        Column(Modifier.weight(1f)) {
            Text(label, color = Paper, fontSize = 14.sp, maxLines = 1)
            if (detail != null) Mono(detail)
        }
        if (online) Box(Modifier.size(7.dp).background(Mint, CircleShape))
    }
}

private data class Section(val page: Page, val tool: Tool? = null) {
    val label
        get() = tool?.title ?: page.label

    val mark
        get() = tool?.glyph ?: page.icon
}

private val sections =
    listOf(Section(Page.Overview)) +
        listOf(
                Tool.History,
                Tool.Security,
                Tool.Processes,
                Tool.Containers,
                Tool.Services,
                Tool.Network,
                Tool.Storage,
            )
            .map { Section(Page.Tools, it) } +
        listOf(
            Section(Page.Files),
            Section(Page.Terminal),
            Section(Page.Tools, Tool.Schedule),
            Section(Page.Tools, Tool.Commands),
        )

@Composable
private fun SectionTabs(page: Page, tool: Tool?, select: (Page, Tool?) -> Unit) {
    val index = sections.indexOfFirst { it.page == page && (page != Page.Tools || it.tool == tool) }
    var expanded by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().glassShell(RoundedCornerShape(22.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SecondaryScrollableTabRow(
            selectedTabIndex = index.coerceAtLeast(0),
            modifier = Modifier.weight(1f).padding(vertical = 3.dp),
            containerColor = Color.Transparent,
            edgePadding = 4.dp,
            divider = {},
            minTabWidth = 84.dp,
            indicator = {
                if (index >= 0)
                    TabRowDefaults.SecondaryIndicator(
                        modifier =
                            Modifier.tabIndicatorOffset(index)
                                .padding(horizontal = 18.dp)
                                .clip(CircleShape),
                        height = 2.dp,
                        color = Mint,
                    )
            },
        ) {
            sections.forEachIndexed { i, section ->
                val tint by
                    androidx.compose.animation.animateColorAsState(
                        if (i == index) Mint else Muted,
                        label = "Tab color",
                    )
                val fill by
                    animateColorAsState(
                        if (i == index) Mint.copy(alpha = .18f) else Color.Transparent,
                        tween(155),
                        label = "Tab background",
                    )
                Row(
                    Modifier.clip(CircleShape)
                        .background(fill)
                        .clickable { select(section.page, section.tool) }
                        .padding(horizontal = 11.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Glyph(section.mark, null, tint, 16.dp)
                    Text(section.label, color = tint, fontSize = 13.sp)
                }
            }
        }
        Box {
            IconButton(onClick = { expanded = true }) {
                Glyph(Mark.GridView, "Server sections", Muted, 18.dp)
            }
            DropdownMenu(expanded, { expanded = false }) {
                sections.forEach { s ->
                    DropdownMenuItem(
                        { Text(s.label) },
                        leadingIcon = { Glyph(s.mark, null) },
                        onClick = {
                            expanded = false
                            select(s.page, s.tool)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun FleetList(
    hosts: List<Host>,
    store: SessionStore,
    privacy: Boolean,
    showTitle: Boolean,
    select: (Host) -> Unit,
    edit: (Host) -> Unit,
    remove: (Host) -> Unit,
    add: () -> Unit,
) {
    var q by rememberSaveable { mutableStateOf("") }
    LazyVerticalGrid(
        columns = GridCells.Adaptive(270.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (showTitle) item(span = { GridItemSpan(maxLineSpan) }) { SectionTitle("Fleet overview") }
        item(span = { GridItemSpan(maxLineSpan) }) { FleetSummary(hosts.size, store) }
        if (hosts.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) { EmptyFleet(add) }
        else {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Your hosts",
                        Modifier.weight(1f),
                        fontWeight = FontWeight.SemiBold,
                        color = Paper,
                    )
                    TextButton(onClick = add) {
                        Glyph(Mark.Add, null)
                        Text("Add host")
                    }
                }
            }
            if (hosts.size > 1)
                item(span = { GridItemSpan(maxLineSpan) }) {
                    OutlinedTextField(
                        q,
                        { q = it },
                        Modifier.fillMaxWidth(),
                        singleLine = true,
                        leadingIcon = { Glyph(Mark.Search, null, Muted) },
                        placeholder = { Text("Find a host or group") },
                    )
                }
            val matches =
                hosts.filter { (it.name + " " + it.group + " " + it.address).contains(q, true) }
            if (matches.isEmpty())
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text("No matching hosts", color = Muted)
                }
            items(matches, key = { it.id }) { h ->
                var actions by remember { mutableStateOf(false) }
                Glass(onClick = { select(h) }) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(11.dp),
                    ) {
                        IconTile(Mark.Dns)
                        Column(Modifier.weight(1f)) {
                            Text(h.name, color = Paper, fontWeight = FontWeight.SemiBold)
                            Mono(if (privacy) "SSH host" else h.user + "@" + h.endpoint)
                        }
                        Box {
                            IconButton(onClick = { actions = true }) {
                                Glyph(Mark.MoreVert, "Host actions", Muted)
                            }
                            DropdownMenu(actions, { actions = false }) {
                                DropdownMenuItem(
                                    { Text("Edit host") },
                                    {
                                        actions = false
                                        edit(h)
                                    },
                                )
                                DropdownMenuItem(
                                    { Text("Remove host") },
                                    {
                                        actions = false
                                        remove(h)
                                    },
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = Rim)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        DotStatus(store.links[h.id]?.status ?: "Saved")
                        if (h.group.isNotBlank()) Mono(h.group)
                    }
                    val sample = store.links[h.id]?.samples?.lastOrNull()
                    if (sample != null)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ResourceMeter(
                                "CPU",
                                sample.cpu,
                                Color(BuildConfig.CPU),
                                Modifier.fillMaxWidth(),
                            )
                            ResourceMeter(
                                "RAM",
                                sample.ram,
                                Color(BuildConfig.RAM),
                                Modifier.fillMaxWidth(),
                            )
                            ResourceMeter("Disk", sample.disk, Mint, Modifier.fillMaxWidth())
                        }
                }
            }
        }
    }
}

@Composable
private fun EmptyFleet(add: () -> Unit) {
    Glass {
        Box(Modifier.fillMaxWidth().height(108.dp), contentAlignment = Alignment.Center) {
            for (d in listOf(98, 74, 52)) Box(
                Modifier.size(d.dp)
                    .border(1.dp, Mint.copy(alpha = if (d == 52) .25f else .08f), CircleShape)
            )
            IconTile(Mark.Dns)
        }
        Text(
            "Connect your first host",
            fontSize = 23.sp,
            letterSpacing = (-.6).sp,
            fontWeight = FontWeight.SemiBold,
            color = Paper,
        )
        Text(
            "Open a shell, manage services, and follow live resource usage over SSH.",
            fontSize = 14.sp,
            color = Muted,
        )
        FilledTonalButton(
            onClick = add,
            colors =
                ButtonDefaults.filledTonalButtonColors(
                    containerColor = Color(0xff275b5e),
                    contentColor = Paper,
                ),
        ) {
            Glyph(Mark.Add, null, Mint, 17.dp)
            Spacer(Modifier.width(6.dp))
            Text("Add host")
        }
    }
}

@Composable
private fun Overview(link: SessionStore.Link, terminal: () -> Unit, files: () -> Unit) {
    val s = link.samples.lastOrNull()
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 8.dp),
    ) {
        item { SectionTitle("Server overview", s?.os) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(
                        Triple("CPU", pct(s?.cpu), Mark.Memory),
                        Triple("Memory", pct(s?.ram), Mark.PieChartOutline),
                        Triple("Root disk", pct(s?.disk), Mark.Storage),
                    )
                    .forEach { (title, value, icon) ->
                        Glass(Modifier.weight(1f)) {
                            Glyph(icon, null, if (title == "Memory") Iris else Mint, 17.dp)
                            Text(
                                value,
                                color = Paper,
                                fontSize = 19.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                            Text(title, color = Muted, fontSize = 11.sp)
                        }
                    }
            }
        }
        item {
            Glass {
                Text("Live usage", color = Paper, fontWeight = FontWeight.SemiBold)
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    ChartLegend("CPU", Color(BuildConfig.CPU))
                    ChartLegend("RAM", Color(BuildConfig.RAM))
                }
                Lines(link.samples)
                Text(
                    link.metricsError.ifBlank {
                        if (link.samples.size < 2) "Waiting for a second sample"
                        else "Uptime  " + s?.uptime + "     Load  " + s?.load
                    },
                    fontSize = 11.sp,
                    color = Muted,
                )
            }
        }
        item {
            Glass {
                Text("Network traffic", fontWeight = FontWeight.SemiBold, color = Paper)
                Mono("↓ " + rate(s?.rxRate) + "     ↑ " + rate(s?.txRate))
                Lines(link.samples, true)
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = terminal, modifier = Modifier.weight(1f)) {
                    Text("Open terminal")
                }
                OutlinedButton(onClick = files, modifier = Modifier.weight(1f)) {
                    Text("Browse files")
                }
            }
        }
    }
}
