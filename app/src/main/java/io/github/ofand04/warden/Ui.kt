package io.github.ofand04.warden

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun WardenScreen() {
    val ctx = LocalContext.current
    val activity = ctx as MainActivity
    val prefs = remember { Prefs(ctx) }
    val scope = rememberCoroutineScope()

    val mode by GuardStatus.mode.collectAsState()
    var plugged by remember { mutableStateOf(Power.isPlugged(ctx)) }
    var charger by remember { mutableStateOf(Power.label(ctx)) }
    var tick by remember { mutableIntStateOf(0) }
    var banner by remember { mutableStateOf<String?>(null) }
    var phase by rememberSaveable { mutableStateOf(0) }

    var channel by remember { mutableStateOf(prefs.channel) }
    var token by remember { mutableStateOf(prefs.botToken) }
    var chatId by remember { mutableStateOf(prefs.chatId) }
    var phone by remember { mutableStateOf(prefs.phone) }
    var busy by remember { mutableStateOf(false) }
    var testMsg by remember { mutableStateOf<String?>(null) }

    DisposableEffect(Unit) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                val t = Power.typeFrom(i)
                plugged = t != 0
                charger = Power.labelFor(t)
            }
        }
        ContextCompat.registerReceiver(
            ctx, receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { runCatching { ctx.unregisterReceiver(receiver) } }
    }

    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        GuardStatus.sync(prefs)
        tick++
    }

    val setup = remember(tick) { SetupState.read(ctx) }

    // ---- launchers
    val camLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        phase = maxOf(phase, 1)
        tick++
    }
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        phase = maxOf(phase, 2)
        tick++
    }
    val adminLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        phase = 3
        tick++
    }
    val credentialLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (it.resultCode == Activity.RESULT_OK) GuardService.disarm(ctx)
    }

    // First launch: camera, then notifications, then device admin, one prompt at a time.
    LaunchedEffect(phase) {
        when (phase) {
            0 -> if (SetupState.hasCamera(ctx)) phase = 1 else camLauncher.launch(Manifest.permission.CAMERA)
            1 -> {
                val needed = Build.VERSION.SDK_INT >= 33 && !SetupState.read(ctx).notifications
                if (needed) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) else phase = 2
            }
            2 -> if (AdminReceiver.isActive(ctx)) phase = 3 else adminLauncher.launch(AdminReceiver.requestIntent(ctx))
        }
    }

    val evidenceRequested by activity.evidenceRequest
    LaunchedEffect(evidenceRequested) {
        if (evidenceRequested) {
            activity.evidenceRequest.value = false
            val ok = Share.launch(ctx, prefs.channel, prefs.phone, Evidence.uris(ctx))
            if (!ok) banner = "Could not open ${prefs.channel.label}."
        }
    }

    // ---- actions
    fun openSettings(intent: Intent) {
        runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    fun fixCamera() {
        val canAsk = ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.CAMERA) ||
            phase < 1
        if (canAsk) {
            camLauncher.launch(Manifest.permission.CAMERA)
        } else {
            openSettings(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")),
            )
        }
    }

    fun onPower() {
        when (mode) {
            Mode.OFF -> {
                val problem = when {
                    !setup.camera -> "Allow camera access first."
                    !setup.admin -> "Enable device admin first."
                    !setup.secure -> "Set a screen lock (PIN, pattern or password) first."
                    !plugged -> "Plug in the charger before arming."
                    !prefs.channelReady() -> prefs.channelHint()
                    else -> null
                }
                if (problem != null) {
                    banner = problem
                } else {
                    banner = null
                    GuardService.arm(ctx)
                }
            }
            Mode.ARMED -> {
                val km = ctx.getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
                val intent = km.createConfirmDeviceCredentialIntent(
                    "Turn off Warden",
                    "Enter your phone password to disarm.",
                )
                if (intent != null) credentialLauncher.launch(intent) else GuardService.disarm(ctx)
            }
            Mode.ALARM -> banner = "Unlock the phone with its password to stop the siren."
        }
    }

    fun findChat() {
        if (busy) return
        if (token.isBlank()) {
            testMsg = "Paste the bot token first."
            return
        }
        busy = true
        testMsg = "Looking for your chat..."
        scope.launch {
            val (id, note) = withContext(Dispatchers.IO) { Telegram.findChatId(token) }
            if (id != null) {
                chatId = id
                prefs.chatId = id
            }
            testMsg = note
            busy = false
        }
    }

    fun runTest() {
        if (busy) return
        if (!setup.camera) {
            testMsg = "Allow camera access first."
            return
        }
        if (!prefs.channelReady()) {
            testMsg = prefs.channelHint()
            return
        }
        busy = true
        testMsg = "Taking photos..."
        scope.launch {
            val cam = SelfieCamera(ctx)
            val shots = try {
                cam.captureAll()
            } finally {
                cam.close()
            }
            if (shots.isEmpty()) {
                testMsg = "No camera produced a photo. Is another app using it?"
                busy = false
                return@launch
            }
            when (prefs.channel) {
                Channel.TELEGRAM -> {
                    testMsg = "Sending..."
                    val r = withContext(Dispatchers.IO) {
                        Telegram.sendPhotos(
                            prefs.botToken, prefs.chatId, shots, "Warden test - " + GuardService.caption(),
                        )
                    }
                    testMsg = if (r.ok) "Test sent: ${shots.size} photo(s) delivered." else "Failed: ${r.detail}"
                }
                else -> {
                    Evidence.clear(ctx)
                    Evidence.save(ctx, shots)
                    val ok = Share.launch(ctx, prefs.channel, prefs.phone, Evidence.uris(ctx))
                    testMsg = if (ok) "Photos ready. Tap send in ${prefs.channel.label}."
                    else "Could not open ${prefs.channel.label}. Is it installed?"
                }
            }
            busy = false
        }
    }

    // ---- layout
    Column(
        Modifier
            .fillMaxWidth()
            .background(Bg)
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Hero(mode, plugged, charger, ::onPower)

        Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            banner?.let { Banner(it) }

            Panel {
                SectionTitle("Send photos to")
                Spacer(Modifier.height(12.dp))
                ChannelPicker(channel) {
                    channel = it
                    prefs.channel = it
                    testMsg = null
                }
                Spacer(Modifier.height(14.dp))
                when (channel) {
                    Channel.TELEGRAM -> {
                        Field("Bot token", token, password = true) {
                            token = it
                            prefs.botToken = it
                        }
                        Spacer(Modifier.height(10.dp))
                        Field("Chat id", chatId, keyboard = KeyboardType.Number) {
                            chatId = it
                            prefs.chatId = it
                        }
                        Spacer(Modifier.height(6.dp))
                        Hint(
                            "Fully automatic. Create a bot with @BotFather, open it, press Start, " +
                                "paste the token and tap Find my chat.",
                        )
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = ::findChat,
                            enabled = !busy,
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, Outline),
                        ) { Text("Find my chat", color = PurpleSoft) }
                    }
                    else -> {
                        Field(
                            "Contact phone (with country code)", phone, keyboard = KeyboardType.Phone,
                        ) {
                            phone = it
                            prefs.phone = it
                        }
                        Spacer(Modifier.height(6.dp))
                        Hint(
                            if (channel == Channel.WHATSAPP) {
                                "${channel.label} has no silent send. Photos are kept privately during an " +
                                    "alarm and a notification lets you forward them once you unlock. " +
                                    "Opens the chat through wa.me when the app is missing."
                            } else {
                                "${channel.label} has no silent send. Photos are kept privately during an " +
                                    "alarm and a notification lets you forward them once you unlock."
                            },
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = ::runTest,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().height(50.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Purple, disabledContainerColor = Surface2,
                    ),
                ) { Text("Send test selfies", fontWeight = FontWeight.SemiBold) }
                testMsg?.let {
                    Spacer(Modifier.height(10.dp))
                    Text(it, color = TextMuted, fontSize = 13.sp)
                }
            }

            Panel {
                SectionTitle("Protection checklist")
                Spacer(Modifier.height(6.dp))
                CheckRow("Camera access", "Needed for selfies from both cameras", setup.camera, required = true) {
                    fixCamera()
                }
                CheckRow("Device admin", "Locks the screen when the alarm fires", setup.admin, required = true) {
                    adminLauncher.launch(AdminReceiver.requestIntent(ctx))
                }
                CheckRow("Screen lock", "A PIN, pattern or password must be set", setup.secure, required = true) {
                    openSettings(Intent(Settings.ACTION_SECURITY_SETTINGS))
                }
                if (Build.VERSION.SDK_INT >= 33) {
                    CheckRow("Notifications", "Shows the protection status", setup.notifications, required = false) {
                        notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }
                }
                CheckRow("Unrestricted battery", "Keeps the guard alive in the background", setup.battery, required = false) {
                    openSettings(
                        Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:${ctx.packageName}"),
                        ),
                    )
                }
                CheckRow("Do Not Disturb access", "Lets the siren override silent modes", setup.dnd, required = false) {
                    openSettings(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
                }
            }

            Footer(ctx)
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ------------------------------------------------------------------ pieces

@Composable
private fun Hero(mode: Mode, plugged: Boolean, charger: String, onTap: () -> Unit) {
    val accent = when (mode) {
        Mode.OFF -> Purple
        Mode.ARMED -> Green
        Mode.ALARM -> Red
    }
    val title = when (mode) {
        Mode.OFF -> "Not protected"
        Mode.ARMED -> "Protected"
        Mode.ALARM -> "Alarm active"
    }
    val subtitle = when (mode) {
        Mode.OFF -> "Plug in your phone, then tap the button to arm."
        Mode.ARMED -> "The siren fires the moment the charger is pulled."
        Mode.ALARM -> "Enter the phone password to stop the siren."
    }
    val pulse = rememberInfiniteTransition(label = "pulse")
    val scale by pulse.animateFloat(
        initialValue = 1f,
        targetValue = if (mode == Mode.OFF) 1f else 1.16f,
        animationSpec = infiniteRepeatable(
            tween(if (mode == Mode.ALARM) 450 else 1700, easing = FastOutSlowInEasing),
            RepeatMode.Reverse,
        ),
        label = "scale",
    )

    Box(
        Modifier
            .fillMaxWidth()
            .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.30f), Bg)))
            .padding(top = 20.dp, bottom = 28.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    painterResource(R.drawable.ic_stat_shield), contentDescription = null,
                    tint = PurpleSoft, modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.size(8.dp))
                Text("Warden", color = TextMain, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(28.dp))
            Box(Modifier.size(224.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .size(204.dp)
                        .scale(scale)
                        .clip(CircleShape)
                        .background(accent.copy(alpha = 0.14f)),
                )
                Box(
                    Modifier
                        .size(160.dp)
                        .clip(CircleShape)
                        .background(Brush.linearGradient(listOf(accent, accent.copy(alpha = 0.65f))))
                        .clickable(onClick = onTap),
                    contentAlignment = Alignment.Center,
                ) { PowerGlyph(Color.White) }
            }
            Spacer(Modifier.height(22.dp))
            Text(title, color = TextMain, fontSize = 26.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp))
            Text(
                subtitle, color = TextMuted, fontSize = 14.sp, textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 36.dp),
            )
            Spacer(Modifier.height(16.dp))
            Row(
                Modifier
                    .clip(RoundedCornerShape(50))
                    .background(Surface1)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(8.dp).clip(CircleShape).background(if (plugged) Green else TextMuted),
                )
                Spacer(Modifier.size(8.dp))
                Text(
                    if (plugged) "Charging" + if (charger.isNotEmpty()) " ($charger)" else "" else "Not charging",
                    color = TextMain, fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
private fun PowerGlyph(color: Color) {
    Canvas(Modifier.size(64.dp)) {
        val s = size.minDimension
        val stroke = Stroke(width = s * 0.11f, cap = StrokeCap.Round)
        drawArc(
            color = color,
            startAngle = -50f,
            sweepAngle = 280f,
            useCenter = false,
            topLeft = Offset(s * 0.1f, s * 0.14f),
            size = Size(s * 0.8f, s * 0.8f),
            style = stroke,
        )
        drawLine(
            color = color,
            start = Offset(s * 0.5f, s * 0.04f),
            end = Offset(s * 0.5f, s * 0.5f),
            strokeWidth = s * 0.11f,
            cap = StrokeCap.Round,
        )
    }
}

@Composable
private fun Panel(content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(Surface1)
            .padding(18.dp),
    ) { content() }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun Hint(text: String) {
    Text(text, color = TextMuted, fontSize = 12.sp, lineHeight = 17.sp)
}

@Composable
private fun Banner(text: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Amber.copy(alpha = 0.14f))
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Warning, contentDescription = null, tint = Amber, modifier = Modifier.size(20.dp))
        Spacer(Modifier.size(10.dp))
        Text(text, color = TextMain, fontSize = 13.sp)
    }
}

@Composable
private fun ChannelPicker(selected: Channel, onSelect: (Channel) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Surface2)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Channel.values().forEach { c ->
            val on = c == selected
            Box(
                Modifier
                    .weight(1f)
                    .height(40.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (on) Purple else Color.Transparent)
                    .clickable { onSelect(c) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    c.label,
                    color = if (on) Color.White else TextMuted,
                    fontSize = 13.sp,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
        }
    }
}

@Composable
private fun Field(
    label: String,
    value: String,
    password: Boolean = false,
    keyboard: KeyboardType = KeyboardType.Text,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = if (password) KeyboardType.Password else keyboard),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = Purple,
            unfocusedBorderColor = Outline,
            focusedTextColor = TextMain,
            unfocusedTextColor = TextMain,
            cursorColor = PurpleSoft,
            focusedLabelColor = PurpleSoft,
            unfocusedLabelColor = TextMuted,
        ),
    )
}

@Composable
private fun CheckRow(title: String, subtitle: String, ok: Boolean, required: Boolean, onFix: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            if (ok) Icons.Rounded.CheckCircle else Icons.Rounded.Warning,
            contentDescription = null,
            tint = if (ok) Green else if (required) Red else Amber,
            modifier = Modifier.size(24.dp),
        )
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = TextMain, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = TextMuted, fontSize = 12.sp)
        }
        if (!ok) {
            Text(
                "Fix",
                color = PurpleSoft,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onFix)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

@Composable
private fun Footer(ctx: Context) {
    val version = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty()
    }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(
            Modifier
                .clip(RoundedCornerShape(50))
                .clickable {
                    runCatching {
                        ctx.startActivity(
                            Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/ofand04"))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                }
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(R.drawable.ic_github), contentDescription = "GitHub",
                tint = TextMuted, modifier = Modifier.size(18.dp),
            )
            Spacer(Modifier.size(8.dp))
            Text("ofand04", color = TextMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
        if (version.isNotEmpty()) Text("Warden $version", color = Outline, fontSize = 11.sp)
    }
}
