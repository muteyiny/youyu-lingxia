package local.youyu.xiaozhang

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.SystemBarStyle
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.toArgb
import androidx.lifecycle.ViewModelProvider
import local.youyu.xiaozhang.ui.Appearance
import local.youyu.xiaozhang.ui.LedgerApp
import local.youyu.xiaozhang.ui.LedgerModel
import local.youyu.xiaozhang.ui.LocalReduceMotion
import local.youyu.xiaozhang.store.PortableSettings

class MainActivity : ComponentActivity() {
    private var contentDrawn = false
    private var paperBackground: Int? = null
    private var widgetAdd by mutableStateOf(false)
    private var openObservations by mutableStateOf(false)
    private var coldIntro by mutableStateOf(false)
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        if (intent.action == local.youyu.xiaozhang.platform.PlanWidgets.ADD) {
            coldIntro = false
            today = localDay()
            widgetAdd = true
        } else if (intent.action == local.youyu.xiaozhang.platform.PaymentOverlayPopup.ACTION_OPEN_OBSERVATIONS) {
            coldIntro = false
            today = localDay()
            openObservations = true
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("pending_widget_add",widgetAdd)
        outState.putBoolean("pending_observations", openObservations)
        super.onSaveInstanceState(outState)
    }

    private fun localDay() = java.time.LocalDate.now((application as YouyuApplication).clock)
    private var today by mutableStateOf(java.time.LocalDate.ofEpochDay(0))
    private val clockChanges = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: android.content.Intent) {
            today = localDay()
            refreshReminderView()
        }
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        (application as YouyuApplication).vaultClipboard.focus(this,hasFocus)
    }

    override fun onResume() {
        super.onResume()
        (application as YouyuApplication).recognition.refreshAccess()
        local.youyu.xiaozhang.platform.PlanReminders.refresh(this)
        refreshReminderView()
    }
    private fun refreshReminderView() {
        val model=ViewModelProvider(this)[LedgerModel::class.java]
        if(model.data!=null) model.run({Unit})
    }
    override fun onStart() {
        super.onStart()
        today = localDay()
        registerReceiver(clockChanges, android.content.IntentFilter().apply {
            addAction(android.content.Intent.ACTION_DATE_CHANGED)
            addAction(android.content.Intent.ACTION_TIME_CHANGED)
            addAction(android.content.Intent.ACTION_TIMEZONE_CHANGED)
        })
    }
    override fun onStop() {
        coldIntro = false
        unregisterReceiver(clockChanges)
        super.onStop()
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        widgetAdd = savedInstanceState?.getBoolean("pending_widget_add") ?: (intent.action == local.youyu.xiaozhang.platform.PlanWidgets.ADD)
        openObservations = savedInstanceState?.getBoolean("pending_observations")
            ?: (intent.action == local.youyu.xiaozhang.platform.PaymentOverlayPopup.ACTION_OPEN_OBSERVATIONS)
        // 标志过场只在冷启动播放；进程恢复与桌面卡片「新增」直接进入
        val firstLaunch = (application as YouyuApplication).takeFirstMainLaunch()
        coldIntro = firstLaunch && savedInstanceState == null && !widgetAdd && !openObservations
        setContent {
            val model = remember { ViewModelProvider(this)[LedgerModel::class.java] }
            val preferences = model.data?.preferences ?: PortableSettings()
            val mode = Appearance.valueOf(preferences.appearance)
            val dark = preferences.usesDark(isSystemInDarkTheme())
            val palette = local.youyu.xiaozhang.ui.paperPaletteFor(
                dark = dark,
                white = preferences.lightStyle == local.youyu.xiaozhang.store.LightStyle.White,
                accent = local.youyu.xiaozhang.ui.FusionAccent.Ice,
            )
            val background=palette.paper.toArgb()
            DisposableEffect(background) {
                paperBackground=background
                if (contentDrawn) window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(background))
                onDispose { }
            }
            DisposableEffect(dark) {
                val bar=if(dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                        else SystemBarStyle.light(android.graphics.Color.TRANSPARENT,android.graphics.Color.DKGRAY)
                enableEdgeToEdge(statusBarStyle=bar,navigationBarStyle=bar)
                onDispose { }
            }
            CompositionLocalProvider(LocalReduceMotion provides preferences.reduceMotion) {
                LedgerApp(
                    model = model,
                    today = today,
                    appearance = mode,
                    widgetAdd = widgetAdd,
                    consumedWidgetAdd = { widgetAdd = false },
                    intro = coldIntro,
                    openObservations = openObservations,
                    consumedObservations = { openObservations = false },
                ) { chosen ->
                    model.run({ model.store.atomic { PortableSettings.read(model.store).copy(appearance=chosen.name).save(model.store) } })
                }
            }
        }
        // Keep the launch window until the content has drawn its first frame.
        val decor = window.decorView
        decor.viewTreeObserver.addOnDrawListener(object : android.view.ViewTreeObserver.OnDrawListener {
            private var posted = false
            override fun onDraw() {
                if (posted) return
                posted = true
                decor.post {
                    decor.viewTreeObserver.removeOnDrawListener(this)
                    contentDrawn=true
                    window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(paperBackground ?: getColor(R.color.paper)))
                }
            }
        })
    }
}
