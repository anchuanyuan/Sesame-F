package io.github.daqinshihuang.sesame.ui.miuix

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import io.github.daqinshihuang.sesame.data.AccountSwitchConfig
import io.github.daqinshihuang.sesame.dingtalk.DdConfigV2
import io.github.daqinshihuang.sesame.dingtalk.DdStatistics
import io.github.daqinshihuang.sesame.ui.HostBridge
import io.github.daqinshihuang.sesame.ui.glass.GlassSupport
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import io.github.daqinshihuang.sesame.R
import io.github.daqinshihuang.sesame.data.Agreement
import io.github.daqinshihuang.sesame.data.AppConfig
import io.github.daqinshihuang.sesame.data.ConfigV2
import io.github.daqinshihuang.sesame.data.RunType
import io.github.daqinshihuang.sesame.data.ViewAppInfo
import io.github.daqinshihuang.sesame.update.AppUpdateManager
import io.github.daqinshihuang.sesame.util.FileUtil
import io.github.daqinshihuang.sesame.util.GitHubApkVerifier
import io.github.daqinshihuang.sesame.util.LanguageUtil
import io.github.daqinshihuang.sesame.util.Log
import io.github.daqinshihuang.sesame.util.PermissionUtil
import io.github.daqinshihuang.sesame.util.Statistics
import io.github.daqinshihuang.sesame.util.Statistics.DataType
import io.github.daqinshihuang.sesame.util.Statistics.TimeType
import io.github.daqinshihuang.sesame.util.ToastUtil
import io.github.daqinshihuang.sesame.util.idMap.UserIdMap
import kotlinx.coroutines.launch
import top.yukonga.miuix.kmp.basic.NavigationBar
import top.yukonga.miuix.kmp.basic.NavigationBarItem
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.RadioButtonPreference
import top.yukonga.miuix.kmp.preference.SliderPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import androidx.compose.ui.window.Dialog
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

/** GitHub 检测到新版更新：首页 banner 版本号后显示「有新版」；检测回调置位触发重组 */
internal val hasUpdateState = mutableStateOf(false)

/** 全 App 共享的滑块模式状态：普通 Java 字段无法触发 Compose 重组，切换必须走这里。 */
private val sliderModeState = mutableStateOf(AppConfig.INSTANCE.sliderMode ?: true)

/** null 表示仍在下载校验文件或计算本机 APK 哈希 */
private val githubBuildState = mutableStateOf<GitHubApkVerifier.State?>(null)

class MiuixMainActivity : MiuixBaseActivity() {


    var runTypeText by mutableStateOf("")

    /** 可观察的激活状态：初始检测中，不能先渲染「已关闭」再等晚到的激活回包 */
    var uiRunType by mutableStateOf<RunType>(RunType.PACKAGE)
    var hasPermission by mutableStateOf(false)

    /** 宿主回包带来的真实框架信息；null 表示该部分无法可靠判断。 */
    var frameworkName by mutableStateOf("检测中")
    var frameworkInjection by mutableStateOf<String?>(null)
    var frameworkRoot by mutableStateOf<Boolean?>(null)

    /** 日志分类同时保存在 Activity 与本地 UI 状态中，分页切换和进程重建后都能恢复。 */
    var selectedLogTab by mutableStateOf(LogTab.RUNTIME)

    fun updateSelectedLogTab(tab: LogTab) {
        selectedLogTab = tab
        getSharedPreferences(UI_STATE_PREFS, MODE_PRIVATE).edit()
            .putString(KEY_SELECTED_LOG_TAB, tab.name)
            .apply()
    }

    private fun restoreSelectedLogTab() {
        val savedName = getSharedPreferences(UI_STATE_PREFS, MODE_PRIVATE)
            .getString(KEY_SELECTED_LOG_TAB, null)
        selectedLogTab = LogTab.entries.firstOrNull { it.name == savedName } ?: LogTab.RUNTIME
    }

    /** 是否已同意条款：界面与 onResume 共用同一份状态，避免两处判断不一致 */
    private var agreed by mutableStateOf(Agreement.isAccepted())

    /** 统计分页：首项是「全部账号合计」，其后按账号；由 refreshStatistics() 重新读取 */
    var statisticsPages by mutableStateOf<List<StatisticsPage>>(emptyList())

    /** 统计版本号：load / 广播刷新后自增,首页 StatisticsTable 订阅它来触发重组 */
    var statisticsVersion by mutableStateOf(0)

    private val handler = Handler(Looper.getMainLooper())
    private var isClick = false
    // 标记是否已通过系统设置页请求过权限，用于 onResume 中检测用户是否已授权
    var hasRequestedPermission by mutableStateOf(false)


    /** 激活探测已重试次数,上限见 MAX_RUN_TYPE_PROBE_TIMES */
    private var runTypeProbeTimes = 0

    /** 上次因令牌无效而补配对的时间,防止伪造回包触发频繁配对 */
    private var lastTokenRepairAt = 0L

    /** 探测代际：忽略离开页面或重新进入前台后仍在途的旧框架查询 */
    private var runTypeProbeGeneration = 0

    private lateinit var titleRunner: Runnable

    init {
        titleRunner = Runnable {
            if (uiRunType == RunType.MODEL) {
                runTypeProbeTimes = 0
                return@Runnable
            }
            runTypeProbeTimes++
            if (runTypeProbeTimes >= MAX_RUN_TYPE_PROBE_TIMES) {
                // 连续探测均无激活证据才落定；框架一次 IPC 失败或宿主慢回包不会触发降级闪烁。
                Log.i("探活#" + MAX_RUN_TYPE_PROBE_TIMES + " 次未收到状态回包，判定未连接（支付宝可能没在运行）")
                ViewAppInfo.setRunTypeByCode(RunType.DISABLE.getCode())
                frameworkName = "未连接（先打开支付宝）"
                frameworkInjection = null
                frameworkRoot = null
                updateSubTitle(RunType.DISABLE)
                return@Runnable
            }
            sendQueryBroadcast()
            handler.postDelayed(titleRunner, 3000)
        }
    }

    companion object {
        private const val UI_STATE_PREFS = "sesame_f_ui_state"
        private const val KEY_SELECTED_LOG_TAB = "selected_log_tab"

        /** 最多探测次数:每次间隔 3 秒,共约 15 秒,覆盖 XposedService 冷启动绑定晚于 Activity 的情况 */
        private const val MAX_RUN_TYPE_PROBE_TIMES = 5

        /** 令牌无效时补配对的最小间隔,避免回包被伪造时频繁配对 */
        private const val TOKEN_REPAIR_INTERVAL_MS = 10_000L

        /** 补配对后延迟再查状态,给配对回包留出落盘时间 */
        private const val TOKEN_REPAIR_RETRY_DELAY_MS = 1_200L


        /**
         * 设备显示名:优先读 ro.product.marketname。
         * 小米/红米及多数模拟器的 ro.product.model 只是内部型号,多设备会重复。
         */
        fun getDeviceDisplayName(): String {
            try {
                val clazz = Class.forName("android.os.SystemProperties")
                val get = clazz.getMethod("get", String::class.java)
                val market = get.invoke(null, "ro.product.marketname") as? String
                if (!market.isNullOrBlank()) {
                    return market
                }
            } catch (e: Throwable) {
                // 取不到市场名就退回内部型号：显示会退化（小米/红米尤其明显），异常要留痕
                Log.debug("getDeviceDisplayName: " + e)
            }
            return Build.MODEL ?: Build.DEVICE ?: ""
        }
    }

    private val broadcastReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val action = intent.action
            if (action != null) {
                when (action) {
                    "io.github.daqinshihuang.sesame.status" -> {
                        // 回包必须带本机已配对的令牌：缺失或对不上就是别人伪造的探活，忽略
                        val token = intent.getStringExtra("token")
                        val localToken = HostBridge.getToken(context)
                        if (token == null || token != localToken) {
                            // 能收到这条定向回包，就说明模块确实注入在支付宝进程里了：
                            // 令牌对不上只影响“可信”，不该让首页一直停在未连接/检测中。
                            Log.i("探活#状态回包令牌不符（模块已注入，待重新配对）")
                            ViewAppInfo.setRunTypeByCode(RunType.MODEL.getCode())
                            runTypeProbeTimes = 0
                            handler.removeCallbacks(titleRunner)
                            frameworkName = "已注入（令牌待修复）"
                            frameworkInjection = null
                            frameworkRoot = null
                            updateSubTitle(RunType.MODEL)
                            // 补一次配对再查，否则会出现「模块已启用却一直显示已关闭」，只能靠重进界面恢复。
                            val now = SystemClock.elapsedRealtime()
                            if (now - lastTokenRepairAt > TOKEN_REPAIR_INTERVAL_MS) {
                                lastTokenRepairAt = now
                                if (localToken != null) {
                                    HostBridge.clearToken(context)
                                }
                                HostBridge.ensurePaired(context)
                                handler.postDelayed({
                                    // 已注入的判定要保留，但配对后仍再查一次，拿回真实框架信息
                                    sendQueryBroadcast()
                                }, TOKEN_REPAIR_RETRY_DELAY_MS)
                            }
                            return
                        }
                        // 模块已被 LSPosed 启用并注入支付宝，标记为已激活
                        ViewAppInfo.setRunTypeByCode(RunType.MODEL.getCode())
                        runTypeProbeTimes = 0
                        handler.removeCallbacks(titleRunner)
                        updateSubTitle(RunType.MODEL)
                        if (intent.getBooleanExtra("frameworkInfoKnown", false)) {
                            frameworkName = intent.getStringExtra("frameworkName")
                                ?.takeIf { it.isNotBlank() } ?: "未知"
                            frameworkInjection = intent.getStringExtra("frameworkInjection")
                                ?.takeIf { it.isNotBlank() }
                            frameworkRoot = if (intent.getBooleanExtra("frameworkRootKnown", false)) {
                                intent.getBooleanExtra("frameworkRoot", false)
                            } else {
                                null
                            }
                        } else {
                            // App 已更新但支付宝仍运行旧宿主时，不沿用任何默认框架猜测。
                            frameworkName = "未知"
                            frameworkInjection = null
                            frameworkRoot = null
                        }
                        if (isClick) {
                            ToastUtil.show(context, "芝麻粒加载状态正常")
                            isClick = false
                        }
                    }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        restoreSelectedLogTab()
        // runType 被模块置为 MODEL（onModuleLoaded）时立即刷新界面，无需手动加载配置
        ViewAppInfo.setRunTypeListener {
            runOnUiThread {
                if (ViewAppInfo.getRunType() == RunType.MODEL) {
                    handler.removeCallbacks(titleRunner)
                }
                updateSubTitle(ViewAppInfo.getRunType())
            }
        }
        updateSubTitle(ViewAppInfo.getRunType())
        // GitHub 更新检测：发现新版时在首页横幅正中显示「有新版」
        AppUpdateManager.checkOnLaunch(this) {
            hasUpdateState.value = true
        }
        GitHubApkVerifier.verifyAsync(this) { state ->
            runOnUiThread { githubBuildState.value = state }
        }
        val intentFilter = IntentFilter()
        intentFilter.addAction("io.github.daqinshihuang.sesame.status")
        // 状态广播来自注入宿主的模块进程 ⇒ EXPORTED；低版本由兼容层忽略该参数
        ContextCompat.registerReceiver(this, broadcastReceiver, intentFilter, ContextCompat.RECEIVER_EXPORTED)
        setAppContent {
            // 未同意协议只渲染门禁页：此阶段不碰宿主、不读统计，已同意的用户行为完全不变
            if (agreed) {
                MainScreen(this)
            } else {
                AgreementScreen(
                    onAgree = {
                        agreed = true
                        // onResume 在未同意时提前返回，这里补一次配对、激活探测与统计读取
                        HostBridge.ensurePaired(this)
                        probeRunType()
                        checkPermissionAndRefresh()
                    },
                    onExit = { finishAffinity() }
                )
            }
            UpdateDialogHost(this)
        }
    }

    override fun onResume() {
        super.onResume()
        // 界面与副作用共用同一份判断：同意状态若在运行期被改变，界面随之退回门禁页
        agreed = Agreement.isAccepted()
        // 未同意协议前不产生任何副作用：不配对宿主、不探测激活状态、不刷统计
        if (!agreed) {
            handler.removeCallbacks(titleRunner)
            return
        }
        // 回到前台补一次配对：首次启动时宿主多半没在跑，用户开完支付宝再回来就通了
        HostBridge.ensurePaired(this)
        probeRunType()
        checkPermissionAndRefresh()
    }

    /** 回到前台重新确认；已确认激活时保持原状态，避免宿主尚未回包造成闪变。 */
    private fun probeRunType() {
        handler.removeCallbacks(titleRunner)
        val generation = ++runTypeProbeGeneration
        runTypeProbeTimes = 0
        if (uiRunType != RunType.MODEL) {
            frameworkName = "检测中"
            frameworkInjection = null
            frameworkRoot = null
            ViewAppInfo.setRunTypeByCode(RunType.PACKAGE.getCode())
            updateSubTitle(RunType.PACKAGE)
        }
        // ContentProvider/框架 IPC 可能阻塞，绝不能占用 Compose 主线程。
        Thread({
            val frameworkRunType = ViewAppInfo.checkRunType()
            runOnUiThread {
                if (generation != runTypeProbeGeneration) return@runOnUiThread
                if (frameworkRunType == RunType.MODEL) {
                    ViewAppInfo.setRunTypeByCode(RunType.MODEL.getCode())
                    runTypeProbeTimes = 0
                    handler.removeCallbacks(titleRunner)
                    updateSubTitle(RunType.MODEL)
                }
            }
        }, "run-type-probe").start()
        sendQueryBroadcast()
        handler.postDelayed(titleRunner, 3000)
    }

    /**
     * 检查文件权限：已授权也要重读统计，否则从配置页或后台返回首页仍是旧值。
     */
    private fun checkPermissionAndRefresh() {
        hasRequestedPermission = false
        if (PermissionUtil.checkFilePermissions(this)) {
            hasPermission = true
            refreshStatistics()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            hasPermission = granted
            if (granted) refreshStatistics()
        }
    }

    /**
     * 重新加载统计并刷新首页。
     * <p>靠可观察的 statisticsVersion 触发重组:静态单例变化不会重组,首页会一直是 0。
     */
    fun refreshStatistics() {
        if (!hasPermission) return
        try {
            // 统计按账号分文件，界面一次读全部账号：首项是合计（默认显示），其后是各账号。
            // 不再读单例：界面进程没有「当前账号」的概念，读单例只会拿到没有归属的那一份。
            val accountOrder = AccountSwitchConfig.getAccountSwitchAccounts()
                .mapIndexed { index, account -> account.uid to index }
                .toMap()
            val perAccount = FileUtil.listAccountStatisticsUids().map { uid ->
                StatisticsPage(uid, UserIdMap.getAccountLabel(uid) ?: uid, Statistics.readFrom(uid))
            }.sortedWith(
                compareBy<StatisticsPage>(
                    { accountOrder[it.userId] ?: Int.MAX_VALUE },
                    { it.label.removePrefix("账号").toIntOrNull() ?: Int.MAX_VALUE },
                    { it.userId.orEmpty() }
                )
            )
            val total = Statistics.aggregate(perAccount.map { it.statistics })
            statisticsPages = listOf(StatisticsPage(null, "全部账号合计", total)) + perAccount
            statisticsVersion++
        } catch (e: Exception) {
            Log.printStackTrace(e)
        }
    }

    fun updateSubTitle(runType: RunType) {
        uiRunType = runType
        runTypeText = when (runType) {
            RunType.DISABLE -> ViewAppInfo.getAppTitle() + "【" + getString(R.string.disable) + "】"
            RunType.MODEL -> ViewAppInfo.getAppTitle() + "【" + getString(R.string.activated) + "】"
            RunType.PACKAGE -> ViewAppInfo.getAppTitle() + "【检测中】"
        }
    }

    fun sendStatus() {
        isClick = true
        HostBridge.send(this, "status", null, null, false)
    }

    /** 向支付宝进程查询本模块注入状态（不弹 Toast），由 titleRunner 周期性调用 */
    fun sendQueryBroadcast() {
        if (HostBridge.getToken(this) == null) {
            // 无令牌时 HostBridge.send 只会发起配对、不会真的查询；这里留痕，避免现场看不出是没配对
            Log.i("探活#本地无令牌，改为发起配对")
        }
        HostBridge.send(this, "status", null, null, false)
    }

    /**
     * 让注入进程整体重启（重新初始化并重挂 hook），用于必须重挂的开关如「最新接口」；
     * 只重载 AppConfig 的 broadcastReloadConfig() 不够。
     */
    fun broadcastRestart() {
        HostBridge.send(this, "restart", null, null, false)
    }

    /** 通知支付宝进程重载共享配置（日志开关等），使开关在注入进程中即时生效 */
    fun broadcastReloadConfig() {
        HostBridge.send(this, "reloadConfig", null, null, false)
    }

    fun openUrl(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            startActivity(intent)
        } catch (e: Exception) {
            ToastUtil.show(this, "无法打开链接")
        }
    }

    fun toggleLanguage() {
        val appConfig = AppConfig.INSTANCE
        appConfig.languageSimplifiedChinese = !appConfig.languageSimplifiedChinese
        if (AppConfig.save()) {
            LanguageUtil.setLocal(this)
            recreate()
        }
    }

    fun isIconHidden(): Boolean {
        val alias = ComponentName(this, "io.github.daqinshihuang.sesame.ui.MainActivityAlias")
        return packageManager.getComponentEnabledSetting(alias) == PackageManager.COMPONENT_ENABLED_STATE_DISABLED
    }

    fun toggleHideIcon() {
        val alias = ComponentName(this, "io.github.daqinshihuang.sesame.ui.MainActivityAlias")
        val state = packageManager.getComponentEnabledSetting(alias)
        val newState = if (state != PackageManager.COMPONENT_ENABLED_STATE_DISABLED) {
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        } else {
            PackageManager.COMPONENT_ENABLED_STATE_DEFAULT
        }
        packageManager.setComponentEnabledSetting(alias, newState, PackageManager.DONT_KILL_APP)
    }

    override fun onPause() {
        super.onPause()
        // 离开前台即停止状态轮询，避免后台无谓广播与泄漏
        handler.removeCallbacks(titleRunner)
        // 顺手把共享目录里的配置整体推给宿主：Android 17 上宿主可能读不到共享目录
        try {
            io.github.daqinshihuang.sesame.ui.HostBridge.pushConfig(this)
        } catch (_: Throwable) {
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(titleRunner)
        runTypeProbeGeneration++
        ViewAppInfo.setRunTypeListener(null)
        try {
            unregisterReceiver(broadcastReceiver)
        } catch (e: Exception) {
            // 未注册成功时注销会抛，属正常路径，留痕即可
            Log.debug("unregisterReceiver: " + e)
        }
    }
}

@Composable
fun MainScreen(activity: MiuixMainActivity) {
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }

    LaunchedEffect(context) { LiquidGlass.ensureLoaded(context) }
    val floatingNav = LiquidGlass.floatingNavEnabled
    // 底栏沉浸后内容会延伸到系统导航栏下方，滚动区域末尾补上导航栏高度，避免最后一行被按键永久遮住
    val navBarInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val pageBackground = MiuixTheme.colorScheme.surface
    val pageAccent = MiuixTheme.colorScheme.primary
    // 底栏采样真实滚动内容（官方 layerBackdrop 录制）；底栏是内容层的兄弟节点，不会录进快照。
    val contentBackdrop = rememberLayerBackdrop(backgroundColor = pageBackground)
    // 卡片不能消费自己所在的 LayerBackdrop（自采样会被官方跳过）；
    // 页面本身是纯色底，用独立采样层提供同样的真实模糊/折射采样源。
    val cardBackdrop = rememberLayerBackdrop(backgroundColor = pageBackground)
    val useGlassBackdrop = floatingNav && LiquidGlass.effectiveLevel != GlassLevel.OFF
            && LiquidGlass.realGlassSupported

    Scaffold(
        bottomBar = {
            // 关闭「悬浮底栏」时回退到库自带的贴底导航栏
            if (!floatingNav) {
                NavigationBar {
                    val icons = listOf(
                        Icons.Filled.Home to "首页",
                        Icons.Filled.Description to "日志",
                        Icons.Filled.Tune to "配置",
                        Icons.Filled.Settings to "设置"
                    )
                    icons.forEachIndexed { index, (icon, label) ->
                        NavigationBarItem(
                            selected = selectedTab == index,
                            onClick = {
                                selectedTab = index
                                if (index == 0) activity.refreshStatistics()
                            },
                            icon = icon,
                            label = label
                        )
                    }
                }
            }
        },
        containerColor = pageBackground,
        // 底部不再预留系统导航栏的高度：内容与页面底色一直铺到屏幕底部，
        // 三键导航栏透明悬浮在内容之上，滚动时内容从按键下方穿过。
        contentWindowInsets = WindowInsets.safeDrawing.only(
            WindowInsetsSides.Top + WindowInsetsSides.Horizontal
        )
    ) { padding ->
        CompositionLocalProvider(LocalLiquidGlassBackdrop provides cardBackdrop) {
            Box(Modifier.fillMaxSize().padding(padding)) {
                if (useGlassBackdrop) {
                    // 卡片不能采样自己所在的图层，之前 cardBackdrop 只带底色，
                    // 卡片实际「模糊的是一块纯色」，所以看起来永远是磨砂白卡。
                    // 这里单独铺一层可采样的底：页面底色 + 首页光带，让卡片也有真实背景可透。
                    Box(
                        Modifier
                            .fillMaxSize()
                            .layerBackdrop(cardBackdrop)
                            .drawBehind {
                                drawGlassBackdropBands(
                                    active = selectedTab == 0,
                                    pageBackground = pageBackground,
                                    accent = pageAccent
                                )
                            }
                    )
                }
                Box(
                    Modifier
                        .fillMaxSize()
                        .then(
                            if (useGlassBackdrop) Modifier.layerBackdrop(contentBackdrop)
                            else Modifier.background(pageBackground)
                        )
                ) {
                    if (useGlassBackdrop && selectedTab == 0) {
                        // 与卡片采样层同款光带：让首页真正「有东西可透」，否则透明玻璃在纯色底上等于白块
                        Box(
                            Modifier
                                .fillMaxSize()
                                .drawBehind {
                                    drawGlassBackdropBands(
                                        active = true,
                                        pageBackground = pageBackground,
                                        accent = pageAccent
                                    )
                                }
                        )
                    }
                    if (selectedTab == 1) {
                        // 日志 tab：直接全屏嵌入日志查看页（横向分类条 + 日志列表），
                        // 自管理滚动，不套外层 verticalScroll；embedded 模式不再重复预留状态栏
                        LogScreen(
                            activity, LogType.RUNTIME, embedded = true,
                            // 底部留出悬浮底栏高度，最后一行日志不被遮住；滚动时内容从底栏下方穿过
                            bottomInset = (if (floatingNav) 88.dp else 12.dp) + navBarInset
                        )
                    } else {
                        Column(
                            Modifier
                                .fillMaxSize()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                // 悬浮底栏时留出高度，最后一项不会被永久遮住；
                                // 滚动过程中内容从底栏下方穿过，形成玻璃透视区
                                .padding(bottom = (if (floatingNav) 88.dp else 12.dp) + navBarInset)
                        ) {
                            when (selectedTab) {
                                0 -> HomeTab(activity)
                                2 -> ConfigTab(activity)
                                3 -> SettingsTab(activity)
                            }
                        }
                    }
                }

                if (floatingNav) {
                    FloatingGlassNavBar(
                        backdrop = if (useGlassBackdrop) contentBackdrop else null,
                        items = listOf(
                            GlassNavItem(Icons.Filled.Home, "首页"),
                            GlassNavItem(Icons.Filled.Description, "日志"),
                            GlassNavItem(Icons.Filled.Tune, "配置"),
                            GlassNavItem(Icons.Filled.Settings, "设置")
                        ),
                        selectedIndex = selectedTab,
                        onSelect = { tab ->
                            selectedTab = tab
                            // 切回首页时刷新数据统计，避免停留在旧值
                            if (tab == 0) activity.refreshStatistics()
                        },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .padding(horizontal = 16.dp)
                            // 内容已铺到屏幕底部，这里上移一个系统导航栏高度，避免和悬浮的三键按键重叠
                            .padding(bottom = 12.dp + navBarInset)
                    )
                }
            }
        }
    }
}

/**
 * 首页玻璃采样底：顶部一层极淡白雾 + 底部主题色冷雾。
 * <p>玻璃必须「有东西可透」，纯色底上再透明也只是白块；这两道光带同时画给卡片采样层与实际内容层，
 * 保证卡片折射到的背景和用户看到的一致。
 */
private fun DrawScope.drawGlassBackdropBands(active: Boolean, pageBackground: Color, accent: Color) {
    if (!active) {
        return
    }
    val dark = pageBackground.luminance() < 0.35f
    drawRect(
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = if (dark) 0.05f else 0.55f),
                Color.Transparent
            ),
            startY = 0f,
            endY = size.height * 0.42f
        )
    )
    drawRect(
        Brush.verticalGradient(
            listOf(
                Color.Transparent,
                accent.copy(alpha = if (dark) 0.08f else 0.05f)
            ),
            startY = size.height * 0.55f,
            endY = size.height
        )
    )
}

@Composable
fun HomeTab(activity: MiuixMainActivity) {
    val context = LocalContext.current
    // 订阅 Compose state：onServiceBind / 状态广播到达时会自动重组刷新首页状态
    val activated = activity.uiRunType == RunType.MODEL
    val version = ViewAppInfo.getAppVersion()

    // 标题与加载状态合并成一张主页横幅；示意图只表达排版，正文仍按统一边线对齐。
    val scheme = MiuixTheme.colorScheme
    val darkCard = scheme.surface.luminance() < 0.35f
    val statusText = if (darkCard) Color(0xFFA5D6A7) else Color(0xFF2E7D32)
    val statusIcon = if (darkCard) Color(0xFF81C784) else Color(0xFF2E7D32)
    GlassCardColumn(
        modifier = Modifier.fillMaxWidth(),
        // 首页试点：叠加底栏胶囊同款浅亮玻璃面，卡片才有「玻璃浮在背景上」的凸面感
        specular = true
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp)) {
            // 标题与状态分居两端；「有新版」放在正中间，检测到更新才出现。
            Box(Modifier.fillMaxWidth()) {
                Text(
                    text = "芝麻粒-F",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = statusText,
                    modifier = Modifier.align(Alignment.CenterStart)
                )
                Text(
                    text = when (activity.uiRunType) {
                        RunType.MODEL -> "已激活"
                        RunType.PACKAGE -> "检测中"
                        RunType.DISABLE -> "已关闭"
                    },
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = statusText,
                    modifier = Modifier.align(Alignment.CenterEnd)
                )
                if (hasUpdateState.value) {
                    Text(
                        text = "🔔 有新版",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = statusText,
                        modifier = Modifier
                            .align(Alignment.Center)
                            .background(
                                statusText.copy(alpha = if (darkCard) 0.20f else 0.12f),
                                RoundedCornerShape(percent = 50)
                            )
                            .clickable {
                                AppUpdateManager.openDialog(context)
                            }
                            .padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 版本和 API 共用同一左边线，不随右侧图标有无而偏移。
                Column {
                    Text(
                        text = "$version (${io.github.daqinshihuang.sesame.BuildConfig.VERSION_CODE})",
                        style = MiuixTheme.textStyles.body2,
                        color = statusText
                    )
                    Text(
                        text = "API 102",
                        style = MiuixTheme.textStyles.body2,
                        color = statusText
                    )
                }
                if (activated) {
                    Image(
                        imageVector = Icons.Filled.CheckCircle,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        alignment = Alignment.Center,
                        colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(statusIcon)
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(16.dp))

    SmallTitle(text = "运行环境")
    CardColumn(specular = true) {
        // 不再放「模块状态」「版本」两行：顶部绿色 banner 已经显示激活状态与版本，重复
        StatusRow("SDK API", Build.VERSION.SDK_INT.toString())
        StatusRow("设备", MiuixMainActivity.getDeviceDisplayName())
        StatusRow("系统架构", Build.SUPPORTED_ABIS?.firstOrNull() ?: "")
        val injection = activity.frameworkInjection
        val frameworkDisplay = if (injection.isNullOrBlank() || activity.frameworkName.contains(injection)) {
            activity.frameworkName
        } else {
            "${activity.frameworkName} $injection"
        }
        StatusRow(
            when (activity.frameworkRoot) {
                true -> "root"
                false -> "免root"
                null -> "框架"
            },
            frameworkDisplay
        )
        val buildState = githubBuildState.value
        StatusRow(
            "GitHub 构建校验",
            when (buildState) {
                GitHubApkVerifier.State.MATCH -> "通过"
                GitHubApkVerifier.State.MISMATCH -> "不通过"
                GitHubApkVerifier.State.UNKNOWN -> "未知"
                null -> "检测中"
            },
            if (buildState == GitHubApkVerifier.State.MISMATCH) Color(0xFFD32F2F) else null
        )
    }
    Spacer(Modifier.height(16.dp))

    SmallTitle(text = "数据统计")
    CardColumn(specular = true) {
        StatisticsTable(activity)
    }
    Spacer(Modifier.height(16.dp))
}

@Composable
fun StatusRow(label: String, value: String, valueColor: Color? = null) {
    // 左右补 16dp，对齐设置页的行（SwitchPreference/ArrowPreference 自带 insideMargin 的左右留白）；
    // 上下**故意**保持 8dp：首页运行环境行距拉到 16dp 会让首屏显示不全
    // 字号字重取 miuix 行样式 token（标题 headline1、摘要 body2），与配置/设置页的 preference 行一致
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MiuixTheme.textStyles.headline1,
            color = MiuixTheme.colorScheme.onBackground
        )
        Text(
            text = value,
            style = MiuixTheme.textStyles.body2,
            color = valueColor ?: MiuixTheme.colorScheme.primary
        )
    }
}

/** 首页「数据统计」的一块：标签 + 该账号的数据；列表首项是全部账号合计 */
data class StatisticsPage(val userId: String?, val label: String, val statistics: Statistics)

@Composable
fun StatisticsTable(activity: MiuixMainActivity) {
    // 订阅 statisticsVersion：load / 广播刷新后自增,触发本表重组读取最新数据
    activity.statisticsVersion
    val pages = activity.statisticsPages
    if (pages.isEmpty()) {
        return
    }
    // 左右滑动切换账号，默认停在首项（全部账号合计）。
    // 循环滑动：页数取超大值、真实下标取模，滑到最后一页继续滑就回到第一页（两个方向都能一直滑）。
    // 起始页对齐到 0（合计），并放在中间，使左右两侧都有足够页可滑。
    val initialPage = remember(pages.size) {
        val base = Int.MAX_VALUE / 2
        base - base % pages.size
    }
    val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { Int.MAX_VALUE })
    // 每次进入首页都回到首项（合计）：pagerState 自身会记住上次页码，不归位就不算「默认显示合计」
    LaunchedEffect(pages.size) {
        pagerState.scrollToPage(initialPage)
    }
    val current = pagerState.currentPage % pages.size
    Column(
        Modifier
            .fillMaxWidth()
            // 左右补 16dp：卡片( CardColumn )自带的 16dp 之外，再补上行内边距，
            // 让表格文字与「模块状态」那些行的标签左边界对齐（都是 48dp），否则整块会贴着卡片边缘更靠左
            // 上下补 16dp：卡片本身不带内边距（各部分自备留白），不补的话表头会贴住卡片上边缘
            .padding(horizontal = 16.dp, vertical = 16.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = pages[current].label,
                style = MiuixTheme.textStyles.headline1,
                color = MiuixTheme.colorScheme.primary
            )
            Spacer(Modifier.weight(1f))
            if (pages.size > 1) {
                // 明示这一块可以左右滑动，否则用户不知道还有别的账号
                Text(
                    text = "${current + 1}/${pages.size}  左右滑动",
                    style = MiuixTheme.textStyles.body2,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary
                )
            }
        }
        HorizontalPager(state = pagerState, modifier = Modifier.fillMaxWidth()) { page ->
            StatisticsGrid(pages[page % pages.size].statistics)
        }
    }
}

/** 单个账号（或合计）的统计表：行=项目、列=今日/本月/今年 */
@Composable
private fun StatisticsGrid(statistics: Statistics) {
    // 钉钉贴贴统计是全局单文件（不分账号），三列直接取日/月/年的贴收、贴送
    val dd = remember { runCatching { DdStatistics.load() }.getOrDefault(DdStatistics.INSTANCE) }
    val ddOf: (TimeType, Boolean) -> Int = { timeType, received ->
        val period = when (timeType) {
            TimeType.DAY -> dd.day
            TimeType.MONTH -> dd.month
            TimeType.YEAR -> dd.year
        }
        if (received) period.received else period.sent
    }
    val rows: List<Pair<String, (TimeType) -> Int>> = listOf(
        "收" to { t -> statistics.dataOf(t, DataType.COLLECTED) },
        "帮" to { t -> statistics.dataOf(t, DataType.HELPED) },
        "浇" to { t -> statistics.dataOf(t, DataType.WATERED) },
        "贴收" to { t -> ddOf(t, true) },
        "贴送" to { t -> ddOf(t, false) },
        "被水" to { t -> statistics.dataOf(t, DataType.WATEREDCOUNT) },
        "浇水" to { t -> statistics.dataOf(t, DataType.WATERINGCOUNT) }
    )
    val columns = listOf(TimeType.DAY, TimeType.MONTH, TimeType.YEAR)
    val headers = listOf("今日", "本月", "今年")

    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Box(Modifier.weight(1f))
            headers.forEach { header ->
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    // 列标题：与行内说明同级（body2），不再用硬编码 13sp
                    Text(
                        text = header,
                        style = MiuixTheme.textStyles.body2,
                        color = MiuixTheme.colorScheme.primary,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
        rows.forEach { (label, valueOf) ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(Modifier.weight(1f)) {
                    // 行标签用 headline1：与「模块状态」等 preference 行的标题同级
                    Text(text = label, style = MiuixTheme.textStyles.headline1, color = MiuixTheme.colorScheme.onBackground)
                }
                columns.forEach { timeType ->
                    val value = valueOf(timeType)
                    Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        // 数值用 body2：与 preference 行的摘要/值同级（原来硬编码 15sp，夹在 14sp/17sp 之间最显割裂）
                        Text(text = value.toString(), style = MiuixTheme.textStyles.body2, color = MiuixTheme.colorScheme.onBackground)
                    }
                }
            }
        }
    }
}

@Composable
fun LogRecordSettings(
    onReloadConfig: () -> Unit,
    onOpenLog: (LogType) -> Unit
) {
    val context = LocalContext.current
    CardColumn {
        ModuleLogSwitch(LogType.TOTAL, "所有模块的结果汇总", onReloadConfig, onOpenLog)
        var forest by remember { mutableStateOf(AppConfig.INSTANCE.enableForestLog ?: true) }
        LogSwitchRow("森林记录", forest, onClick = { onOpenLog(LogType.FOREST) }) {
            forest = it
            AppConfig.INSTANCE.enableForestLog = it
            AppConfig.save()
            onReloadConfig()
            if (!it) FileUtil.clearLog("forest")
        }
        ModuleLogSwitch(LogType.MODULE_FRIEND, null, onReloadConfig, onOpenLog)
        var farm by remember { mutableStateOf(AppConfig.INSTANCE.enableFarmLog ?: true) }
        LogSwitchRow("庄园记录", farm, onClick = { onOpenLog(LogType.FARM) }) {
            farm = it
            AppConfig.INSTANCE.enableFarmLog = it
            AppConfig.save()
            onReloadConfig()
            if (!it) FileUtil.clearLog("farm")
        }
        var goldenBeans by remember { mutableStateOf(AppConfig.INSTANCE.enableGoldenBeansLog ?: true) }
        LogSwitchRow("金豆记录", goldenBeans, onClick = { onOpenLog(LogType.GOLDENBEANS) }) {
            goldenBeans = it
            AppConfig.INSTANCE.enableGoldenBeansLog = it
            AppConfig.save()
            onReloadConfig()
            if (!it) FileUtil.clearLog("goldenbeans")
        }
        var other by remember { mutableStateOf(AppConfig.INSTANCE.enableOtherLog ?: true) }
        LogSwitchRow("其他记录", other, onClick = { onOpenLog(LogType.OTHER) }) {
            other = it
            AppConfig.INSTANCE.enableOtherLog = it
            AppConfig.save()
            onReloadConfig()
            if (!it) FileUtil.clearLog("other")
        }
        var info by remember { mutableStateOf(AppConfig.INSTANCE.enableInfoLog ?: true) }
        LogSwitchRow("信息记录", info, onClick = { onOpenLog(LogType.INFO) }) {
            info = it
            AppConfig.INSTANCE.enableInfoLog = it
            AppConfig.save()
            onReloadConfig()
            if (!it) FileUtil.clearLog("info")
        }
        var tieTie by remember { mutableStateOf(AppConfig.INSTANCE.enableViewTieTieLog ?: true) }
        LogSwitchRow(
            "贴浇记录", tieTie,
            onClick = { onOpenLog(LogType.TIETIE) },
            summary = "钉钉贴贴/浇水流水，仅控制展示"
        ) {
            tieTie = it
            AppConfig.INSTANCE.enableViewTieTieLog = it
            AppConfig.save()
            onReloadConfig()
        }
        var debug by remember { mutableStateOf(AppConfig.INSTANCE.enableDebugLog ?: false) }
        LogSwitchRow(
            "抓包记录", debug,
            onClick = { onOpenLog(LogType.DEBUG) },
            // 同时是 /debugHandler 的门禁：开了等于允许 PC 端打任意 RPC
            summary = "同时允许 PC 调试"
        ) {
            debug = it
            AppConfig.INSTANCE.enableDebugLog = it
            AppConfig.save()
            if (it) {
                // 副本由宿主写入，未配对时只能等它下次加载
                if (!HostBridge.isPaired(context)) {
                    ToastUtil.show(context, "已开启，打开支付宝后生效")
                }
            } else {
                // 关闭即撤销副本：宿主那条 reloadConfig 在未配对、宿主未运行或频控命中时都不生效
                HostBridge.revokeMirrorToken(context)
            }
            onReloadConfig()
            // 关闭时**不清空** debug 日志：抓到的包是排查证据，要清空请到日志页点「删除」
        }
        var error by remember { mutableStateOf(AppConfig.INSTANCE.enableViewErrorLog ?: true) }
        LogSwitchRow("异常日志", error, onClick = { onOpenLog(LogType.ERROR) }) {
            error = it
            AppConfig.INSTANCE.enableViewErrorLog = it
            AppConfig.save()
            onReloadConfig()
            if (!it) FileUtil.clearLog("error")
        }
        var runtime by remember { mutableStateOf(AppConfig.INSTANCE.enableViewRuntimeLog ?: true) }
        LogSwitchRow("运行日志", runtime, onClick = { onOpenLog(LogType.RUNTIME) }) {
            runtime = it
            AppConfig.INSTANCE.enableViewRuntimeLog = it
            AppConfig.save()
            onReloadConfig()
            if (!it) FileUtil.clearLog("runtime")
        }
    }
}

@Composable
private fun ModuleLogSwitch(
    logType: LogType,
    summary: String?,
    onReloadConfig: () -> Unit,
    onOpenLog: (LogType) -> Unit
) {
    val code = if (logType == LogType.TOTAL) "TOTAL" else logType.name.removePrefix("MODULE_")
    var enabled by remember(logType) { mutableStateOf(AppConfig.INSTANCE.isModuleLogEnabled(code)) }
    LogSwitchRow(logType.displayName, enabled, summary = summary, onClick = { onOpenLog(logType) }) {
        enabled = it
        AppConfig.INSTANCE.setModuleLogEnabled(code, it)
        AppConfig.save()
        onReloadConfig()
        if (!it) FileUtil.clearLog(logType.prefix)
    }
}

/** 日志留存：保留天数与窗口显示条数，放在设置页「功能」卡片下方。 */
@Composable
fun LogRetentionSettings(onReloadConfig: () -> Unit) {
    SmallTitle(text = "留存")
    CardColumn {
        var keepDays by remember {
            mutableFloatStateOf((AppConfig.INSTANCE.logKeepDays ?: 3).coerceIn(1, 30).toFloat())
        }
        SliderModePreference(
            title = "保留天数",
            summary = "超过 ${keepDays.roundToInt()} 天的日志会自动清理",
            value = keepDays,
            valueRange = 1f..30f,
            onValueChange = { keepDays = it },
            onValueChangeFinished = {
                val value = keepDays.roundToInt().coerceIn(1, 30)
                keepDays = value.toFloat()
                AppConfig.INSTANCE.logKeepDays = value
                AppConfig.save()
                onReloadConfig()
            }
        )
        var maxEntries by remember {
            mutableFloatStateOf((AppConfig.INSTANCE.logMaxEntries ?: 500).coerceIn(50, 10000).toFloat())
        }
        SliderModePreference(
            title = "显示条数",
            summary = "更改后重新打开日志生效",
            value = maxEntries,
            valueRange = 50f..10000f,
            onValueChange = { maxEntries = it },
            onValueChangeFinished = {
                val value = maxEntries.roundToInt().coerceIn(50, 10000)
                maxEntries = value.toFloat()
                AppConfig.INSTANCE.logMaxEntries = value
                AppConfig.save()
                onReloadConfig()
            }
        )

        var blacklistReset by remember {
            mutableStateOf(AppConfig.INSTANCE.blacklistResetEnabled ?: false)
        }
        SwitchPreference(
            title = "黑名单重置",
            summary = "自动取消勾选所有黑名单（按时间00:00时执行）",
            checked = blacklistReset,
            onCheckedChange = { enabled ->
                blacklistReset = enabled
                AppConfig.INSTANCE.blacklistResetEnabled = enabled
                if (enabled) {
                    AppConfig.INSTANCE.scheduleBlacklistResetFromNow()
                }
                AppConfig.save()
                onReloadConfig()
            }
        )
        if (blacklistReset) {
            var resetDays by remember {
                mutableFloatStateOf((AppConfig.INSTANCE.blacklistResetDays ?: 1).toFloat())
            }
            SliderModePreference(
                title = "黑名单周期",
                summary = "到达所选周期后的 00:00 执行",
                value = resetDays,
                valueRange = 1f..30f,
                onValueChange = { resetDays = it },
                onValueChangeFinished = {
                    AppConfig.INSTANCE.blacklistResetDays = resetDays.roundToInt().coerceIn(1, 30)
                    AppConfig.INSTANCE.scheduleBlacklistResetFromNow()
                    AppConfig.save()
                    onReloadConfig()
                }
            )
        }
    }
    Spacer(Modifier.height(16.dp))
}

/**
 * 独立「日志开关」页：设置-功能-日志开关进入。
 * 与日志页共享同一份配置，改完立即广播宿主重载。
 */
class MiuixLogSettingsActivity : MiuixBaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val host = this
        setAppContent {
            Scaffold(
                topBar = { LogTopBar(title = "日志开关", onBack = { finish() }) },
                containerColor = MiuixTheme.colorScheme.surface
            ) { padding ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .padding(padding)
                        .verticalScroll(rememberScrollState())
                        .padding(top = 8.dp)
                ) {
                    LogRecordSettings(
                        onReloadConfig = { HostBridge.send(host, "reloadConfig", null, null, false) },
                        onOpenLog = { type ->
                            host.startActivity(
                                Intent(host, MiuixLogViewerActivity::class.java)
                                    .putExtra(LogType.EXTRA_LOG_TYPE, type.name)
                            )
                        }
                    )
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

/**
 * 日志条目行：点按整行进详情，右侧开关控制是否记录；用库的 SwitchPreference 保证字体与设置页一致。
 * <p>insideMargin 覆写为 8dp（库默认 16dp）贴合原行距；它没有 onClick，外层再套一层可点区域。
 */
@Composable
fun LogSwitchRow(
    title: String,
    checked: Boolean,
    onClick: () -> Unit,
    summary: String? = null,
    onCheckedChange: (Boolean) -> Unit
) {
    Box(Modifier.fillMaxWidth()) {
        SwitchPreference(
            title = title,
            summary = summary,
            checked = checked,
            onCheckedChange = onCheckedChange,
            // 覆写库默认的 16dp 上下内边距，尽量贴近日志页原来的行距（左右仍是 16dp，与设置页一致）
            insideMargin = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
        )
        // 库的 preference 行自带 clickable/ripple，会把触摸吞掉（实测套在外层的 clickable 收不到事件），
        // 所以压在它**上层**盖一层透明可点区域：只盖标题侧，右侧给开关留出 72dp，
        // 这样"点标题进日志、点开关只切开关"
        Box(
            Modifier
                .matchParentSize()
                .padding(end = 72.dp)
                .clickable(onClick = onClick)
                // 这层盖在库的 SwitchPreference 之上，miuix 0.9.4 的 semantics 合并会把下层的行标题吞掉
                // （无障碍树里读不到「森林记录」等标题），这里把标题补回语义
                .semantics { contentDescription = title }
        )
    }
}

/** 打开日志查看器(显示指定日志类型的全部条目) */
fun openLog(activity: MiuixMainActivity, logType: LogType) {
    try {
        activity.startActivity(
            Intent(activity, MiuixLogViewerActivity::class.java)
                .putExtra(LogType.EXTRA_LOG_TYPE, logType.name)
        )
    } catch (t: Throwable) {
        Log.printStackTrace(t)
    }
}

/**
 * 可左滑露出「删除」的账号行。
 * <p>miuix 0.9.4 没有滑动组件，这里用 Animatable + detectHorizontalDragGestures 自绘：
 * 内容整体左移、露出底层的删除区；同一时间只允许一行展开（由外部 revealedKey 控制）。
 * <p>行里的 ArrowPreference 自带 clickable，只消费点按、不消费移动，所以父级仍能拿到拖动事件。
 */
@Composable
internal fun SwipeRevealRow(
    rowKey: String,
    revealedKey: String?,
    onRevealChange: (String?) -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val actionWidth = 88.dp
    val actionWidthPx = with(LocalDensity.current) { actionWidth.toPx() }
    val offsetX = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val revealed = revealedKey == rowKey

    LaunchedEffect(revealed) {
        offsetX.animateTo(if (revealed) -actionWidthPx else 0f, tween(180))
    }

    Box(
        modifier
            .fillMaxWidth()
            .clipToBounds()
    ) {
        // 底层：删除操作区。只有开始左滑后才组合出来——miuix 的 preference 行本身不画背景，
        // 常驻的话会从卡片底色里透出来，看起来像「没滑动就展开」
        if (offsetX.value < -0.5f) {
            Row(
                Modifier.matchParentSize(),
                horizontalArrangement = Arrangement.End
            ) {
                Box(
                    Modifier
                        .fillMaxHeight()
                        .width(actionWidth)
                        .background(Color(0xFFD93A3A))
                        .clickable {
                            onRevealChange(null)
                            onDelete()
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Text("删除", color = Color.White)
                }
            }
        }
        // 上层：行内容，跟着手指平移
        Box(
            Modifier
                .offset { IntOffset(offsetX.value.roundToInt(), 0) }
                .pointerInput(rowKey) {
                    detectHorizontalDragGestures(
                        onHorizontalDrag = { change, dragAmount ->
                            change.consume()
                            scope.launch {
                                offsetX.snapTo((offsetX.value + dragAmount).coerceIn(-actionWidthPx, 0f))
                            }
                        },
                        onDragEnd = {
                            val shouldReveal = offsetX.value <= -actionWidthPx / 2f
                            onRevealChange(if (shouldReveal) rowKey else null)
                            scope.launch {
                                offsetX.animateTo(if (shouldReveal) -actionWidthPx else 0f, tween(180))
                            }
                        },
                        onDragCancel = {
                            val shouldReveal = offsetX.value <= -actionWidthPx / 2f
                            onRevealChange(if (shouldReveal) rowKey else null)
                            scope.launch {
                                offsetX.animateTo(if (shouldReveal) -actionWidthPx else 0f, tween(180))
                            }
                        }
                    )
                }
        ) {
            content()
        }
    }
}

@Composable
fun ConfigTab(activity: MiuixMainActivity) {
    val context = LocalContext.current
    // 删除账号后自增，触发重新扫描账号目录
    var refreshKey by remember { mutableIntStateOf(0) }
    val items = remember(refreshKey) {
        // (userId, 标题, 副标题)：标题固定为「账号N」保证单行不换行，昵称/账号放副标题
        val list = ArrayList<Triple<String?, String, String?>>()
        var accountCount = 0
        try {
            val dir = FileUtil.CONFIG_DIRECTORY_FILE
            dir.listFiles()?.forEach { configDir ->
                if (configDir.isDirectory) {
                    val userId = configDir.name
                    UserIdMap.loadSelf(userId)
                    val userEntity = UserIdMap.get(userId)
                    val label = UserIdMap.getAccountLabel(userId) ?: userId
                    // 副标题优先显示「昵称:账号」；新用户尚未被模块钩子同步资料（self.json 不存在）时
                    // 回退显示 userId 本身，避免空白且仍能区分账号
                    // 副标题优先显示「昵称:账号」；昵称缺失时只显示账号，不再出现字面 "null"
                    val summary = userEntity?.let { ue ->
                        ue.showName?.let { name -> "$name: ${ue.account}" } ?: (ue.account ?: userId)
                    } ?: userId
                    accountCount++
                    list.add(Triple(userId, label, summary))
                }
            }
        } catch (e: Exception) {
            Log.printStackTrace(e)
        }
        // 「默认」不是账号，只是新账号的模板；一个账号都没同步到时要说明原因，
        // 否则用户会以为模块获取不到账号，改完设置又发现没有落盘目标。
        list.add(0, Triple(null, "默认",
            if (accountCount == 0) "尚未同步到支付宝账号：先在支付宝登录，并让模块运行一次" else null))
        list
    }

    // 删除确认：只有点了左滑露出的「删除」才弹，避免误触不可恢复操作
    var pendingDelete by remember { mutableStateOf<Triple<String, String, String?>?>(null) }
    // 同一时间只允许展开一行
    var revealedUid by remember { mutableStateOf<String?>(null) }

    Text(
        text = "配置",
        fontSize = 32.sp,
        fontWeight = FontWeight.Bold,
        color = MiuixTheme.colorScheme.onBackground,
        modifier = Modifier.padding(top = 8.dp, bottom = 12.dp)
    )

    SmallTitle(text = "支付宝")
    CardColumn {
        // 全局配置：只存「在这里改过」的字段，账号开启「使用全局配置」后按「账号为底 + 全局覆盖」生效
        ArrowPreference(
            title = "全局配置",
            summary = "所有模块共用一份，账号切到全局模式时生效",
            onClick = {
                context.startActivity(
                    Intent(context, MiuixSettingsActivity::class.java)
                        .putExtra("userId", ConfigV2.GLOBAL_USER_ID)
                )
            }
        )
        items.forEach { (userId, title, summary) ->
            val openSettings = {
                val intent = Intent(context, MiuixSettingsActivity::class.java)
                if (userId != null) intent.putExtra("userId", userId)
                context.startActivity(intent)
            }
            if (userId == null) {
                // 「默认」不是账号，只提供进入配置
                ArrowPreference(title = title, summary = summary, onClick = openSettings)
            } else {
                SwipeRevealRow(
                    rowKey = userId,
                    revealedKey = revealedUid,
                    onRevealChange = { revealedUid = it },
                    onDelete = {
                        revealedUid = null
                        // 宿主运行中它的注入进程会持续写账号目录，删完立刻被重建，所以直接拒绝
                        if (FileUtil.isHostRunning()) {
                            ToastUtil.show(context, "支付宝正在运行，请先在系统里强制停止支付宝，再删除账号")
                        } else {
                            pendingDelete = Triple(userId, title, summary)
                        }
                    }
                ) {
                    ArrowPreference(title = title, summary = summary, onClick = openSettings)
                }
            }
        }
    }
    // 钉钉（贴贴）：与支付宝同结构；没有钉钉账号配置时只显示「默认」
    val ddUsers = remember { runCatching { DdConfigV2.listUserIds() }.getOrDefault(emptyList<String>()) }
    SmallTitle(text = "钉钉")
    CardColumn {
        ArrowPreference(
            title = "默认",
            summary = if (ddUsers.isEmpty()) "尚未读取到钉钉账号，仅默认配置可用" else null,
            onClick = { context.startActivity(Intent(context, MiuixDdSettingsActivity::class.java)) }
        )
        ddUsers.forEach { uid ->
            ArrowPreference(
                title = uid,
                onClick = {
                    context.startActivity(
                        Intent(context, MiuixDdSettingsActivity::class.java).apply {
                            putExtra(MiuixDdSettingsActivity.EXTRA_USER_ID, uid)
                        }
                    )
                }
            )
        }
    }
    Spacer(Modifier.height(16.dp))

    pendingDelete?.let { target ->
        val display = if (target.third.isNullOrBlank()) target.second else "${target.second}（${target.third}）"
        ConfirmDialog(
            title = "删除账号",
            text = "将删除 $display 的配置、状态与备份，无法恢复。该账号下次登录时会重新出现，并从默认配置开始。",
            onConfirm = {
                pendingDelete = null
                revealedUid = null
                val deleted = FileUtil.deleteAccount(target.first)
                // 模块 App 若正持有该账号配置，卸载掉，避免继续往已删除的目录写
                ConfigV2.unload()
                refreshKey++
                ToastUtil.show(context, if (deleted) "已删除账号 ${target.second}" else "删除失败，请检查存储权限")
            },
            onDismiss = { pendingDelete = null }
        )
    }
    Spacer(Modifier.height(16.dp))

    // 功能：全局配置（不分账号），与上面的「按账号配置」并列放在配置页更合理
    SmallTitle(text = "功能")
    CardColumn {
        // 多号切换相关配置都是全局的，集中在这一处设置，不再分散到每个账号的独立设置里
        ArrowPreference(
            title = "多号切换",
            summary = "自动切号、账号顺序、常态保持账号等（全局生效）",
            onClick = { context.startActivity(Intent(context, MiuixAccountSwitchActivity::class.java)) }
        )
        // 定时任务：按账号单独指定什么时刻跑哪些功能模块
        ArrowPreference(
            title = "定时任务",
            summary = "按账号设置功能模块的独立定时（全局生效）",
            onClick = { context.startActivity(Intent(context, MiuixTaskScheduleActivity::class.java)) }
        )
        // 滑块模式只影响模块 App 的数值输入方式；共享状态让所有已打开页面立即重组，无需重启。
        BooleanSwitch("滑块模式", sliderModeState.value, summary = "关闭后使用窗口输入数值") {
            AppConfig.INSTANCE.sliderMode = it
            AppConfig.save()
            sliderModeState.value = it
        }
        // 这几项原先是「按账号」存在账号配置里，现改为全局配置 AppConfig（模块级，不分账号）
        var newRpc by remember { mutableStateOf(AppConfig.INSTANCE.newRpc ?: true) }
        BooleanSwitch("最新接口", newRpc, summary = "最低支持 v10.3.96.8100") {
            AppConfig.INSTANCE.newRpc = it
            AppConfig.save()
            newRpc = it
            // 换接口要重挂 RPC bridge，必须让注入进程整体重启（只重载配置不够）
            activity.broadcastRestart()
        }
        var showToast by remember { mutableStateOf(AppConfig.INSTANCE.showToast ?: true) }
        BooleanSwitch("气泡提示", showToast) {
            AppConfig.INSTANCE.showToast = it
            AppConfig.save()
            showToast = it
            activity.broadcastReloadConfig()
        }
        val initialToastOffset = remember { AppConfig.INSTANCE.toastOffsetY ?: 0 }
        var toastOffsetY by remember { mutableFloatStateOf(initialToastOffset.toFloat()) }
        val toastOffsetRange = remember {
            minOf(-1000, initialToastOffset).toFloat()..maxOf(1000, initialToastOffset).toFloat()
        }
        SliderModePreference(
            title = "纵向偏移",
            summary = "正数向下，负数向上",
            value = toastOffsetY,
            valueRange = toastOffsetRange,
            valueText = "${toastOffsetY.roundToInt()} px",
            onValueChange = { toastOffsetY = it },
            onValueChangeFinished = {
                val value = toastOffsetY.roundToInt()
                toastOffsetY = value.toFloat()
                AppConfig.INSTANCE.toastOffsetY = value
                AppConfig.save()
                activity.broadcastReloadConfig()
            }
        )
        var enableOnGoing by remember { mutableStateOf(AppConfig.INSTANCE.enableOnGoing ?: false) }
        BooleanSwitch("开启状态栏禁删", enableOnGoing) {
            AppConfig.INSTANCE.enableOnGoing = it
            AppConfig.save()
            enableOnGoing = it
            activity.broadcastReloadConfig()
        }
        var closeCaptchaDialog by remember { mutableStateOf(AppConfig.INSTANCE.closeCaptchaDialog ?: true) }
        BooleanSwitch("屏蔽部分弹窗", closeCaptchaDialog) {
            AppConfig.INSTANCE.closeCaptchaDialog = it
            AppConfig.save()
            closeCaptchaDialog = it
            activity.broadcastReloadConfig()
        }
        var gameAutoCapture by remember { mutableStateOf(AppConfig.INSTANCE.gameAutoCapture ?: true) }
        var gameCaptureActive by remember { mutableStateOf(AppConfig.INSTANCE.gameCaptureActive ?: false) }
        BooleanSwitch(
            "开启抓包（含小程序数据）", gameAutoCapture,
            summary = "允许手动监控小程序/小游戏网络请求；不开放 PC 调试"
        ) {
            gameAutoCapture = it
            AppConfig.INSTANCE.gameAutoCapture = it
            if (!it) {
                gameCaptureActive = false
                AppConfig.INSTANCE.gameCaptureActive = false
            }
            AppConfig.save()
            activity.broadcastReloadConfig()
        }
        BooleanSwitch(
            "抓包重点监控（手动开始/停止）", gameCaptureActive,
            summary = if (gameAutoCapture) "开始后到支付宝操作目标小程序，报文写入「抓包」分类；停止后立即断记"
            else "请先开启上方的小程序抓包"
        ) {
            if (it && !gameAutoCapture) {
                ToastUtil.show(context, "请先开启小程序抓包")
                return@BooleanSwitch
            }
            gameCaptureActive = it
            AppConfig.INSTANCE.gameCaptureActive = it
            AppConfig.save()
            activity.broadcastReloadConfig()
            if (it && !HostBridge.isPaired(context)) {
                ToastUtil.show(context, "监控已开启，打开支付宝后生效")
            }
        }
    }
}

@Composable
fun SettingsTab(activity: MiuixMainActivity) {
    val context = LocalContext.current

    Text(
        text = "设置",
        fontSize = 32.sp,
        fontWeight = FontWeight.Bold,
        color = MiuixTheme.colorScheme.onBackground,
        modifier = Modifier.padding(top = 8.dp, bottom = 12.dp)
    )

    SmallTitle(text = "功能")
    CardColumn {
        ArrowPreference(
            title = "好友统计",
            onClick = { context.startActivity(Intent(context, MiuixFriendStatsActivity::class.java)) }
        )
        ArrowPreference(
            title = "扩展功能",
            onClick = { context.startActivity(Intent(context, MiuixExtensionsActivity::class.java)) }
        )
        ArrowPreference(
            title = "日志开关",
            onClick = { context.startActivity(Intent(context, MiuixLogSettingsActivity::class.java)) }
        )
    }
    Spacer(Modifier.height(16.dp))

    // 日志留存（原「日志设置」）紧跟在功能卡片下方
    LogRetentionSettings { activity.broadcastReloadConfig() }

    SmallTitle(text = "系统")
    CardColumn {
        // 文件权限：常驻显示当前授权状态，未授权时点击直接跳到系统授权页
        val hasFilePerm = try {
            PermissionUtil.checkFilePermissions(context)
        } catch (e: Exception) {
            activity.hasPermission
        }
        ArrowPreference(
            title = "文件权限",
            summary = if (hasFilePerm) "已授权：可读写共享目录与配置备份" else "未授权：配置、日志与备份无法正常读写，点此申请",
            onClick = {
                if (hasFilePerm) {
                    ToastUtil.show(context, "文件权限已授权")
                } else {
                    try {
                        PermissionUtil.checkOrRequestFilePermissions(activity)
                        activity.hasRequestedPermission = true
                    } catch (e: Exception) {
                        ToastUtil.show(context, "申请权限失败")
                    }
                }
            }
        )
        var iconHidden by remember { mutableStateOf(activity.isIconHidden()) }
        BooleanSwitch("隐藏图标", iconHidden) {
            activity.toggleHideIcon()
            iconHidden = activity.isIconHidden()
        }
        var darkMode by remember { mutableStateOf(AppConfig.INSTANCE.darkMode ?: false) }
        BooleanSwitch("深色模式", darkMode) {
            AppConfig.INSTANCE.darkMode = it
            AppConfig.save()
            darkMode = it
            activity.recreate()
        }
        var logViewByRun by remember { mutableStateOf(AppConfig.INSTANCE.logViewByRun ?: false) }
        BooleanSwitch("日志查看切换", logViewByRun) {
            AppConfig.INSTANCE.logViewByRun = it
            AppConfig.save()
            logViewByRun = it
        }
        var followSystem by remember { mutableStateOf(AppConfig.INSTANCE.followSystem ?: true) }
        BooleanSwitch("跟随系统设置", followSystem) {
            AppConfig.INSTANCE.followSystem = it
            AppConfig.save()
            followSystem = it
            activity.recreate()
        }
        var keepWifiOnWake by remember { mutableStateOf(AppConfig.INSTANCE.keepWifiOnWake ?: true) }
        BooleanSwitch("定时唤醒时保持 WiFi 连接", keepWifiOnWake) {
            AppConfig.INSTANCE.keepWifiOnWake = it
            AppConfig.save()
            keepWifiOnWake = it
        }
        var batteryPerm by remember { mutableStateOf(AppConfig.INSTANCE.batteryPerm ?: true) }
        BooleanSwitch("申请支付宝后台权限", batteryPerm) {
            AppConfig.INSTANCE.batteryPerm = it
            AppConfig.save()
            batteryPerm = it
        }
        if (batteryPerm) {
            val hasPerm = try {
                val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
                pm?.isIgnoringBatteryOptimizations("com.eg.android.AlipayGphone") == true
            } catch (e: Exception) {
                false
            }
            if (!hasPerm) {
                ArrowPreference(
                    title = "立即申请权限",
                    onClick = {
                        try {
                            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK
                                data = Uri.parse("package:" + "com.eg.android.AlipayGphone")
                            }
                            context.startActivity(intent)
                        } catch (e: Exception) {
                            ToastUtil.show(context, "申请权限失败")
                        }
                    }
                )
            }
        }
        var wakeScreenOnNetworkFail by remember { mutableStateOf(AppConfig.INSTANCE.wakeScreenOnNetworkFail ?: false) }
        BooleanSwitch("网络失败时点亮屏幕", wakeScreenOnNetworkFail, "夜间深度睡眠下亮屏可打断深度休眠，给网络重连一个机会") {
            AppConfig.INSTANCE.wakeScreenOnNetworkFail = it
            AppConfig.save()
            wakeScreenOnNetworkFail = it
        }
    }
    Spacer(Modifier.height(16.dp))

    SmallTitle(text = "外观")
    LaunchedEffect(context) { LiquidGlass.ensureLoaded(context) }
    val monetEnabled = LiquidGlass.monetEnabled
    val floatingNavEnabled = LiquidGlass.floatingNavEnabled
    val glassLevel = LiquidGlass.level
    val effectiveGlassLevel = LiquidGlass.effectiveLevel
    var showGlassLevelDialog by remember { mutableStateOf(false) }
    CardColumn {
        SwitchPreference(
            checked = monetEnabled,
            onCheckedChange = { LiquidGlass.setMonetEnabled(context, it) },
            title = "动态取色",
            summary = if (LiquidGlass.monetSupported) {
                "跟随系统壁纸颜色 (Android 12+)"
            } else {
                "当前系统低于 Android 12，不支持动态取色"
            }
        )
        SwitchPreference(
            checked = floatingNavEnabled,
            onCheckedChange = { LiquidGlass.setFloatingNavEnabled(context, it) },
            title = "悬浮底栏",
            summary = "在主界面使用悬浮底栏；Android 13 以下效果不完整"
        )
        ArrowPreference(
            title = "液态玻璃",
            summary = when {
                glassLevel == GlassLevel.ENHANCED && effectiveGlassLevel != glassLevel ->
                    "当前设备不支持背景模糊，已按「标准」渲染"
                else -> "${glassLevel.label}：${glassLevel.summary}"
            },
            onClick = { showGlassLevelDialog = true }
        )
    }
    Spacer(Modifier.height(16.dp))

    if (showGlassLevelDialog) {
        Dialog(onDismissRequest = { showGlassLevelDialog = false }) {
            val dialogShape = RoundedCornerShape(16.dp)
            Box(
                Modifier
                    .fillMaxWidth()
                    .shadow(20.dp, dialogShape, clip = false)
                    .background(MiuixTheme.colorScheme.surface, dialogShape)
                    .border(1.dp, MiuixTheme.colorScheme.onSurface.copy(alpha = 0.12f), dialogShape)
                    .padding(vertical = 8.dp)
            ) {
                Column(Modifier.fillMaxWidth()) {
                    Text(
                        text = "液态玻璃",
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        color = MiuixTheme.colorScheme.onBackground
                    )
                    GlassLevel.entries.forEach { lv ->
                        RadioButtonPreference(
                            title = lv.label,
                            summary = lv.summary,
                            selected = glassLevel == lv,
                            onClick = {
                                LiquidGlass.setLevel(context, lv)
                                // 选增强档时保留弹窗，便于接着调下方的玻璃强度；其他档关闭
                                if (lv != GlassLevel.ENHANCED) showGlassLevelDialog = false
                            }
                        )
                    }
                    // 玻璃强度：仅真玻璃（增强档）出现；低版本提示原因并置灰不可选
                    if (glassLevel == GlassLevel.ENHANCED) {
                        Text(
                            text = "玻璃强度",
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                            color = MiuixTheme.colorScheme.onBackground
                        )
                        GlassRefraction.entries.forEach { r ->
                            RadioButtonPreference(
                                title = "${r.label}（${r.dp}dp）",
                                summary = if (GlassSupport.canRefract) "边缘折射强度，越大边缘弯曲越明显" else "需要 Android 13 及以上",
                                selected = LiquidGlass.refraction == r,
                                onClick = { if (GlassSupport.canRefract) LiquidGlass.setRefraction(context, r) }
                            )
                        }
                    }
                }
            }
        }
    }

    SmallTitle(text = "关于")
    CardColumn {
        ArrowPreference(
            title = "关于应用",
            onClick = { context.startActivity(Intent(context, MiuixAboutActivity::class.java)) }
        )
    }
    Spacer(Modifier.height(16.dp))

}

/**
 * 全局数值输入控件：滑块模式开启时使用 SliderPreference，关闭时恢复旧版展开输入窗口。
 * 两种模式共用同一份配置值，输入合法整数后立即提交，切换模式不影响已保存配置。
 */
@Composable
fun SliderModePreference(
    title: String,
    summary: String? = null,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    valueText: String? = null,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    var expanded by remember(title) { mutableStateOf(false) }
    var text by remember(title) { mutableStateOf(value.roundToInt().toString()) }
    val toggleInput = {
        text = value.roundToInt().toString()
        expanded = !expanded
    }
    if (sliderModeState.value) {
        SliderPreference(
            title = title,
            summary = summary,
            value = value,
            valueRange = valueRange,
            valueText = valueText,
            onClick = toggleInput,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished
        )
    } else {
        val displaySummary = listOfNotNull(valueText, summary).joinToString(" · ")
        ArrowPreference(
            title = title,
            summary = displaySummary.ifBlank { "点击输入数值" },
            onClick = toggleInput
        )
    }
    if (expanded) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            top.yukonga.miuix.kmp.basic.TextField(
                value = text,
                onValueChange = { input ->
                    val allowNegative = valueRange.start < 0f
                    val filtered = input.filterIndexed { index, c ->
                        c.isDigit() || (c == '-' && index == 0 && allowNegative)
                    }
                    text = filtered
                    filtered.toIntOrNull()?.let { parsed ->
                        val value = parsed.coerceIn(
                            valueRange.start.roundToInt(),
                            valueRange.endInclusive.roundToInt()
                        )
                        onValueChange(value.toFloat())
                        onValueChangeFinished()
                    }
                },
                label = "",
                colors = liquidTextFieldColors(),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
fun BooleanSwitch(title: String, checked: Boolean, summary: String? = null, onCheckedChange: (Boolean) -> Unit) {
    SwitchPreference(
        title = title,
        summary = summary,
        checked = checked,
        onCheckedChange = onCheckedChange
    )
}

@Composable
fun CardColumn(
    modifier: Modifier = Modifier,
    showShadow: Boolean = true,
    /** 叠加底栏胶囊同款浅亮玻璃面；目前只在首页试点 */
    specular: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    // 统一走液态玻璃容器：玻璃开关在此读取一次，全 App 卡片同状态；
    // 关闭或设备不支持时，内部自动降级为普通半透明圆角卡片。
    GlassCardColumn(
        modifier = modifier,
        showShadow = showShadow,
        specular = specular,
        content = content
    )
}
