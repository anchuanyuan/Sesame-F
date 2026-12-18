package io.github.daqinshihuang.sesame.ui.miuix

import android.content.Context
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect as ComposeRenderEffect
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.daqinshihuang.sesame.ui.glass.DropletBarState
import io.github.daqinshihuang.sesame.ui.glass.GlassSpringSpec
import kotlin.math.abs
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextFieldColors
import top.yukonga.miuix.kmp.basic.TextFieldDefaults
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.glass.glassPanel
import top.yukonga.miuix.kmp.material.EdgeStroke
import top.yukonga.miuix.kmp.material.EdgeStrokes
import top.yukonga.miuix.kmp.material.GlassMaterial
import top.yukonga.miuix.kmp.material.GlassMaterials
import top.yukonga.miuix.kmp.material.GlassRefract
import top.yukonga.miuix.kmp.material.GlassShadows
import top.yukonga.miuix.kmp.material.GlassShape
import top.yukonga.miuix.kmp.material.GlassStyle
import top.yukonga.miuix.kmp.material.GlassStyles
import top.yukonga.miuix.kmp.material.isRuntimeShaderSupported
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * 液态玻璃：MIUIX 官方 miuix-glass / miuix-blur 提供背景采样、磨砂、折射、高光与投影，
 * 本项目保留统一的卡片容器、底栏液滴拖拽手势与档位开关（换引擎、保接口）。
 *
 * - Android 13+：官方 glassPanel 真玻璃，视觉参数由官方 GlassStyles 维护；
 * - 增强档开启折射光照（shading），标准档关闭；
 * - 低版本、独立页面或关闭玻璃时，静默降级为原模拟圆角样式。
 * 自研 kyant 实现见归档分支 archive/kyant-liquid-glass（docs/液态玻璃迁移与回滚.md）。
 */
/**
 * 液态玻璃档位：
 * - [STANDARD] 官方真玻璃（Android 13+）关闭折射；低版本降级为半透明渐变、描边与柔光；
 * - [ENHANCED] 官方真玻璃 + 边缘折射与光照（Android 13+）；
 * - 不支持 RuntimeShader 的设备自动退回半透明渐变、描边与柔光。
 */
enum class GlassLevel(val code: Int, val label: String, val summary: String) {
    OFF(0, "关闭", "卡片与底栏使用不透明纯色"),
    STANDARD(1, "标准", "真实背景磨砂（Android 13+），低版本半透明渐变"),
    ENHANCED(2, "增强", "标准效果 + 边缘折射与光照（Android 13+）");

    companion object {
        fun fromCode(code: Int): GlassLevel = entries.firstOrNull { it.code == code } ?: ENHANCED
    }
}

/** 玻璃折射强度：仅真玻璃（API 33+ 增强档）生效，对应 refractionHeight/refractionAmount 的 dp 值 */
enum class GlassRefraction(val code: Int, val dp: Int, val label: String) {
    WEAK(0, 16, "弱"),
    MEDIUM(1, 24, "中"),
    STRONG(2, 32, "强");

    companion object {
        fun fromCode(code: Int): GlassRefraction = entries.firstOrNull { it.code == code } ?: MEDIUM
    }
}

/** 降级卡片的视觉参数；所有页面共用同一套来源，避免观感漂移 */
internal data class GlassSpec(
    val surfaceTop: Float,
    val surfaceBottom: Float,
    val borderStrong: Float,
    val borderWeak: Float
)

/** 卡片圆角：全项目统一，改这一处即可全局对齐 */
val GlassCardShape = RoundedCornerShape(24.dp)

/** 卡片专用的独立背景采样源，避免消费卡片自身所在的 LayerBackdrop。 */
internal val LocalLiquidGlassBackdrop = compositionLocalOf<Backdrop?> { null }

object LiquidGlass {

    private const val PREFS_NAME = "sesame_f_ui_state"
    private const val KEY_LEVEL = "liquid_glass_level"
    private const val KEY_REFRACTION = "liquid_glass_refraction"
    /** 旧版布尔开关，仅用于迁移，不再写入 */
    private const val KEY_ENABLED = "liquid_glass_enabled"
    private const val KEY_MONET = "monet_enabled"
    private const val KEY_FLOATING_NAV = "floating_nav_enabled"

    private var loaded = false

    /** 液态玻璃档位；默认增强，读取本地偏好后覆盖 */
    var level by mutableStateOf(GlassLevel.ENHANCED)
        private set

    /** 玻璃折射强度；默认中档，读取本地偏好后覆盖 */
    var refraction by mutableStateOf(GlassRefraction.MEDIUM)
        private set

    /** 实际生效档位：设备不支持 RenderEffect 时，增强档自动降为标准档 */
    val effectiveLevel: GlassLevel
        get() = when {
            level == GlassLevel.OFF -> GlassLevel.OFF
            level == GlassLevel.ENHANCED && !supported -> GlassLevel.STANDARD
            else -> level
        }

    /** 是否有任何玻璃效果（非关闭档） */
    val glassActive: Boolean
        get() = effectiveLevel != GlassLevel.OFF

    /**
     * 是否允许录制背景层做实时磨砂。
     * <p>只有 API 31+ 能真正模糊；更低的版本即使录了也只能画出未模糊的整页快照，
     * 等于每帧多录一遍列表却得不到效果。低端机同样不录——整页录制是滑动掉帧的主因，
     * 这里用不透明的表面色换流畅（设置里的玻璃档位仍然生效，只是不再采样背景）。
     */
    var backdropSampling by mutableStateOf(true)
        private set

    /** Monet 动态取色；默认开启（Android 12 以下无效） */
    var monetEnabled by mutableStateOf(true)
        private set

    /** 悬浮分页底栏；默认开启 */
    var floatingNavEnabled by mutableStateOf(true)
        private set

    /** 官方真玻璃是否可用（miuix-blur 引擎，API 33+ 且支持 RuntimeShader） */
    val supported: Boolean by lazy {
        Build.VERSION.SDK_INT >= 33 && runCatching { isRuntimeShaderSupported() }.getOrDefault(false)
    }

    /**
     * 是否真的走官方真玻璃管线。
     * <p>低端机即使硬件支持也退回半透明渐变：整页模糊 + 折射的 GPU 开销会把切页/滑动拖慢，
     * 这里按「牺牲观感保流畅」处理，设置里的档位仍然可调，只是不再启用真玻璃。
     */
    val realGlassSupported: Boolean
        get() = supported && backdropSampling

    /** 设备是否支持 Monet 动态取色（Android 12+） */
    val monetSupported: Boolean
        get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

    fun ensureLoaded(context: Context) {
        if (loaded) return
        val sp = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        // 低端机默认标准档：增强档要真实折射与光照，是这些设备上最贵的一段绘制
        val defaultLevel = if (io.github.daqinshihuang.sesame.util.DevicePerf.isLowEnd(context)) {
            GlassLevel.STANDARD
        } else {
            GlassLevel.ENHANCED
        }
        level = if (sp.contains(KEY_LEVEL)) {
            GlassLevel.fromCode(sp.getInt(KEY_LEVEL, defaultLevel.code))
        } else {
            // 旧版只有开/关：开 → 默认档（低版本会自动降为标准），关 → 关闭档
            val migrated = if (sp.getBoolean(KEY_ENABLED, true)) defaultLevel else GlassLevel.OFF
            sp.edit().putInt(KEY_LEVEL, migrated.code).apply()
            migrated
        }
        monetEnabled = sp.getBoolean(KEY_MONET, true)
        refraction = GlassRefraction.fromCode(sp.getInt(KEY_REFRACTION, GlassRefraction.MEDIUM.code))
        floatingNavEnabled = sp.getBoolean(KEY_FLOATING_NAV, true)
        // 低版本没有真实的背景模糊、低端机录整页会掉帧：这两种情况都不再采样背景
        backdropSampling = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                && !io.github.daqinshihuang.sesame.util.DevicePerf.isLowEnd(context)
        loaded = true
    }

    fun setLevel(context: Context, value: GlassLevel) {
        level = value
        loaded = true
        prefs(context).edit().putInt(KEY_LEVEL, value.code).apply()
    }

    fun setRefraction(context: Context, value: GlassRefraction) {
        refraction = value
        loaded = true
        prefs(context).edit().putInt(KEY_REFRACTION, value.code).apply()
    }

    fun setMonetEnabled(context: Context, value: Boolean) {
        monetEnabled = value
        loaded = true
        prefs(context).edit().putBoolean(KEY_MONET, value).apply()
    }

    fun setFloatingNavEnabled(context: Context, value: Boolean) {
        floatingNavEnabled = value
        loaded = true
        prefs(context).edit().putBoolean(KEY_FLOATING_NAV, value).apply()
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /**
     * 磨砂玻璃表面色。浅色主题用近白冷调（比纯白页面略冷一点点，足够让玻璃边界被高光/描边/
     * 阴影勾勒出来，又不会把卡片压成灰面板），深色主题用深灰。所有卡片/底栏的玻璃填充都基于
     * 这个颜色，而不是 scheme.surface。
     */
    internal fun glassSurface(dark: Boolean): Color =
        if (dark) Color(0xFF1C1D21) else Color(0xFFEFF2F6)

    /** 降级卡片参数：surfaceTop/Bottom 故意取相等，列表行填充为纯色，避免 GPU 渐变条带。 */
    internal fun cardSpec(level: GlassLevel): GlassSpec = when (level) {
        GlassLevel.OFF -> GlassSpec(0.96f, 0.96f, 0f, 0f)
        GlassLevel.STANDARD -> GlassSpec(0.34f, 0.34f, 0.98f, 0.50f)
        GlassLevel.ENHANCED -> GlassSpec(0.36f, 0.36f, 1.00f, 0.55f)
    }

    /** 仅在支持时返回模糊效果（GlassSurface 顶栏的系统 RenderEffect 路径，API 31+）；调用方需判空 */
    internal fun blurEffect(radius: Float): ComposeRenderEffect? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && Api31.canBlur()) {
            runCatching { Api31.blur(radius) }.getOrNull()
        } else {
            null
        }

    /** 独立持有 API 31 调用，避免低版本加载类时解析 RenderEffect */
    private object Api31 {
        @RequiresApi(Build.VERSION_CODES.S)
        fun canBlur(): Boolean = runCatching {
            RenderEffect.createBlurEffect(1f, 1f, Shader.TileMode.CLAMP)
        }.isSuccess

        @RequiresApi(Build.VERSION_CODES.S)
        fun blur(radius: Float): ComposeRenderEffect =
            RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.CLAMP).asComposeRenderEffect()
    }
}

/**
 * 官方玻璃样式：深浅色取官方预置，折射档位映射为官方 ior（折射率）。
 * 视觉参数此后由 MIUIX 官方维护，跟随官方升级自动获得渲染优化。
 */
internal fun liquidGlassStyle(dark: Boolean): GlassStyle {
    val base = if (dark) GlassStyles.CommonMediumRegularDark else GlassStyles.CommonMediumRegularLowLight
    val ior = when (LiquidGlass.refraction) {
        GlassRefraction.WEAK -> 1.2f
        GlassRefraction.MEDIUM -> 1.45f
        GlassRefraction.STRONG -> 1.8f
    }
    return base.copy(refract = GlassRefract(ior = ior))
}

/** 卡片/底栏玻璃体材质：官方色层（SoftLight/HardLight 提亮去雾），避免「雾蒙蒙」 */
internal fun liquidGlassMaterial(dark: Boolean): GlassMaterial =
    if (dark) GlassMaterials.PuredThinGlassDark else GlassMaterials.PuredThinGlassLight

/** 边缘光描边：增强卡片与页面的分界 */
internal fun liquidGlassStroke(dark: Boolean, big: Boolean = true): EdgeStroke = when {
    dark && big -> EdgeStrokes.BigDark
    dark -> EdgeStrokes.MiddleDark
    big -> EdgeStrokes.BigLight
    else -> EdgeStrokes.MiddleLight
}

/**
 * 统一的卡片容器。所有页面经由 [CardColumn] 走到这里，因此开关一处生效、全局一致。
 */
@Composable
fun GlassCardColumn(
    modifier: Modifier = Modifier,
    /** 列表行等会被 LazyColumn 按项裁剪的场景传 false：投影画在项外会被裁掉，只剩暗色残边 */
    showShadow: Boolean = true,
    /**
     * 是否叠加底栏选中胶囊同款的「浅亮玻璃面」。
     * <p>默认关闭：卡片面积大，整片高光会盖掉折射与背景，反而更不透；
     * 试点页面按需开启后再视观感推广。
     */
    specular: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(context) { LiquidGlass.ensureLoaded(context) }

    val level = LiquidGlass.effectiveLevel
    val glass = level != GlassLevel.OFF
    val backdrop = LocalLiquidGlassBackdrop.current
    val realGlass = glass && backdrop != null && LiquidGlass.realGlassSupported
    val spec = LiquidGlass.cardSpec(level)
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.35f
    val glassBase = LiquidGlass.glassSurface(dark)
    val shape = remember { GlassCardShape }
    val density = LocalDensity.current

    val glassModifier = if (realGlass) {
        // 官方管线：背景采样 + 磨砂 + 边缘光照 + 投影由 glassPanel 统一渲染；
        // 标准档关闭折射光照（shading=false），增强档开启。
        Modifier.glassPanel(
            backdrop = requireNotNull(backdrop),
            shape = GlassShape(cornerRadius = 24.dp),
            style = liquidGlassStyle(dark),
            material = liquidGlassMaterial(dark),
            // 官方边缘光会随折射软化；清晰描边由最上层单独绘制
            shading = level == GlassLevel.ENHANCED,
            shadow = if (showShadow) GlassShadows.Regular else null
        )
    } else {
        // Android 12 以下、独立页面或关闭玻璃时保留原模拟样式。
        Modifier
            .shadow(
                elevation = if (glass) 26.dp else 4.dp,
                shape = shape,
                clip = false,
                ambientColor = if (dark) Color(0x1C000000) else Color(0x16000000),
                spotColor = if (dark) Color(0x32000000) else Color(0x28000000)
            )
            .clip(shape)
            .drawBehind {
                val radius = with(density) { 24.dp.toPx() }
                val corner = CornerRadius(radius)
                if (glass) {
                    // 模拟方案必须使用不透明填充，避免柔和投影透过卡片形成色带。
                    drawRoundRect(
                        brush = if (dark) {
                            Brush.verticalGradient(
                                listOf(Color(0xFF26282F), Color(0xFF33363E), Color(0xFF26282F))
                            )
                        } else {
                            Brush.verticalGradient(
                                listOf(Color(0xFFF2F6FB), Color.White, Color(0xFFF2F6FB))
                            )
                        },
                        cornerRadius = corner
                    )
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = if (dark) 0.25f else 0.65f),
                                Color.Transparent
                            ),
                            startY = 0f,
                            endY = size.height * 0.5f
                        ),
                        cornerRadius = corner
                    )
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            listOf(
                                Color.Transparent,
                                Color.Black.copy(alpha = if (dark) 0.22f else 0.06f)
                            ),
                            startY = size.height * 0.5f,
                            endY = size.height
                        ),
                        cornerRadius = corner
                    )
                    val inset = with(density) { 1.2.dp.toPx() }
                    val strokeW = with(density) { 1.dp.toPx() }
                    drawRoundRect(
                        brush = SolidColor(Color.White.copy(alpha = if (dark) 0.35f else 0.5f)),
                        topLeft = Offset(inset, inset),
                        size = Size(size.width - inset * 2f, size.height - inset * 2f),
                        cornerRadius = CornerRadius((radius - inset).coerceAtLeast(0f)),
                        style = Stroke(strokeW)
                    )
                    drawRoundRect(
                        brush = if (dark) {
                            Brush.verticalGradient(
                                listOf(
                                    Color.White.copy(alpha = spec.borderStrong),
                                    Color.White.copy(alpha = spec.borderWeak),
                                    Color.White.copy(alpha = spec.borderStrong * 0.8f)
                                )
                            )
                        } else {
                            Brush.verticalGradient(
                                listOf(
                                    Color.White.copy(alpha = spec.borderStrong),
                                    Color(0xFFC8CFDC).copy(alpha = spec.borderWeak),
                                    Color.White.copy(alpha = spec.borderStrong * 0.85f)
                                )
                            )
                        },
                        topLeft = Offset(strokeW / 2f, strokeW / 2f),
                        size = Size(size.width - strokeW, size.height - strokeW),
                        cornerRadius = CornerRadius((radius - strokeW / 2f).coerceAtLeast(0f)),
                        style = Stroke(strokeW)
                    )
                } else {
                    drawRoundRect(brush = SolidColor(scheme.surface), cornerRadius = corner)
                    val strokeW = with(density) { 1.dp.toPx() }
                    drawRoundRect(
                        brush = SolidColor(scheme.surfaceContainer.copy(alpha = 0.6f)),
                        topLeft = Offset(strokeW / 2f, strokeW / 2f),
                        size = Size(size.width - strokeW, size.height - strokeW),
                        cornerRadius = CornerRadius((radius - strokeW / 2f).coerceAtLeast(0f)),
                        style = Stroke(strokeW)
                    )
                }
            }
    }

    Box(modifier = modifier.fillMaxWidth().then(glassModifier)) {
        if (realGlass && specular) {
            // 底栏选中胶囊同款的「浅亮玻璃面」。必须画在内容之下，否则会盖住文字；
            // 白度按面积调低（胶囊约 0.9，大卡片 0.44~0.52），避免整块变白、背景透不出来。
            Box(
                Modifier.matchParentSize().drawBehind {
                    val radius = with(density) { 24.dp.toPx() }
                    val corner = CornerRadius(radius)
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            if (dark) {
                                listOf(
                                    Color.White.copy(alpha = 0.14f),
                                    scheme.primary.copy(alpha = 0.05f),
                                    Color.White.copy(alpha = 0.10f)
                                )
                            } else {
                                listOf(
                                    Color.White.copy(alpha = 0.52f),
                                    scheme.primary.copy(alpha = 0.03f),
                                    Color.White.copy(alpha = 0.44f)
                                )
                            }
                        ),
                        cornerRadius = corner
                    )
                    // 顶部镜面高光：只覆盖上半部分，制造玻璃鼓起的光带
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            listOf(
                                Color.White.copy(alpha = if (dark) 0.10f else 0.34f),
                                Color.Transparent
                            ),
                            startY = 0f,
                            endY = size.height * 0.5f
                        ),
                        cornerRadius = corner
                    )
                }
            )
        }
        Column(modifier = Modifier.fillMaxWidth(), content = content)
        if (realGlass) {
            // 折射层之外再画一条锐利的圆角细边，避免官方边缘光把卡片四周糊成灰雾。
            Box(
                Modifier.matchParentSize().drawBehind {
                    val strokeW = with(density) { 1.dp.toPx() }
                    val radius = with(density) { 24.dp.toPx() }
                    drawRoundRect(
                        brush = if (specular) {
                            Brush.verticalGradient(
                                listOf(
                                    Color.White.copy(alpha = if (dark) 0.55f else 0.96f),
                                    Color.White.copy(alpha = if (dark) 0.14f else 0.30f),
                                    Color(0xFFB8C4D4).copy(alpha = if (dark) 0.22f else 0.34f)
                                )
                            )
                        } else if (dark) {
                            Brush.verticalGradient(
                                listOf(
                                    Color.White.copy(alpha = 0.46f),
                                    Color.White.copy(alpha = 0.14f),
                                    Color.White.copy(alpha = 0.30f)
                                )
                            )
                        } else {
                            Brush.verticalGradient(
                                listOf(
                                    Color.White.copy(alpha = 0.98f),
                                    Color(0xFFB8C4D4).copy(alpha = 0.58f),
                                    Color.White.copy(alpha = 0.82f)
                                )
                            )
                        },
                        topLeft = Offset(strokeW / 2f, strokeW / 2f),
                        size = Size(size.width - strokeW, size.height - strokeW),
                        cornerRadius = CornerRadius(radius - strokeW / 2f),
                        style = Stroke(strokeW)
                    )
                }
            )
        }
    }
}

/** 底栏的一个条目 */
data class GlassNavItem(
    val icon: ImageVector,
    val label: String
)

/**
 * 沉浸式液玻面板：在自身形状内绘制身后内容快照并加磨砂，叠加半透明表面色与顶部高光。
 * 用于顶栏/搜索栏等"内容从下方穿过"的区域。[backdrop] 为 null 或玻璃关闭时降级为不透明表面色。
 */
@Composable
fun GlassSurface(
    backdrop: GraphicsLayer?,
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(0.dp),
    content: @Composable BoxScope.() -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(context) { LiquidGlass.ensureLoaded(context) }
    val scheme = MiuixTheme.colorScheme
    val level = LiquidGlass.effectiveLevel
    val glass = level != GlassLevel.OFF && backdrop != null
    val darkGlass = scheme.surface.luminance() < 0.35f
    val glassBase = LiquidGlass.glassSurface(darkGlass)
    val blur = remember(level, darkGlass) {
        if (glass) LiquidGlass.blurEffect(if (darkGlass) 42f else 55f) else null
    }
    var offsetInParent by remember { mutableStateOf(Offset.Zero) }
    Box(
        modifier = modifier
            .onGloballyPositioned { offsetInParent = it.positionInParent() }
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        // 不做玻璃采样时用完全不透明表面色：0.97 仍会让列表文字透出 3%，
                        // 在日志页顶栏上表现为标题/分类条后面有淡淡的重影
                        glassBase.copy(alpha = if (glass) 0.32f else 1f),
                        glassBase.copy(alpha = if (glass) 0.44f else 1f)
                    )
                )
            )
    ) {
        if (backdrop != null && blur != null) {
            Box(
                Modifier
                    .matchParentSize()
                    .graphicsLayer { renderEffect = blur }
                    .drawBehind {
                        translate(-offsetInParent.x, -offsetInParent.y) {
                            drawLayer(backdrop)
                        }
                    }
            )
        }
        if (glass) {
            Box(
                Modifier
                    .matchParentSize()
                    .drawBehind {
                        drawRect(Color.White.copy(alpha = if (darkGlass) 0.01f else 0.06f))
                        drawRect(
                            Brush.verticalGradient(
                                colors = listOf(
                                    Color.White.copy(alpha = if (darkGlass) 0.18f else 0.58f),
                                    Color.Transparent
                                ),
                                startY = 0f,
                                endY = size.height * 0.72f
                            )
                        )
                    }
            )
        }
        content()
    }
}

/**
 * 悬浮液态玻璃底栏。
 *
 * [backdrop] 是页面内容录制出的图层：底栏在自己形状内把这张「身后的截图」绘制出来并加模糊，
 * 于是滚动内容经过底栏下方时会出现真实磨砂效果（截图中底栏里的文字虚影）。
 *
 * 模糊不可用（低版本 / 设备不支持）时只保留半透明背景，不报错。
 */
@Composable
fun FloatingGlassNavBar(
    backdrop: Backdrop?,
    items: List<GlassNavItem>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    LaunchedEffect(context) { LiquidGlass.ensureLoaded(context) }

    val scheme = MiuixTheme.colorScheme
    val level = LiquidGlass.effectiveLevel
    val glass = level != GlassLevel.OFF
    val realGlass = glass && backdrop != null && LiquidGlass.realGlassSupported
    val darkGlass = scheme.surface.luminance() < 0.35f
    val glassBase = LiquidGlass.glassSurface(darkGlass)
    val shape = remember { RoundedCornerShape(percent = 50) }
    val density = LocalDensity.current

    // 整条底栏是悬浮玻璃胶囊；选中项胶囊再叠加一层更亮的凸起液玻。
    val canRefract = level == GlassLevel.ENHANCED

    // 单一液滴状态提升到外层，便于「整条底栏随按压一起膨胀」
    val dropletState = remember(items.size) { DropletBarState(items.size) }
    val dropletScope = rememberCoroutineScope()

    val barModifier = if (realGlass) {
        // 官方管线：整栏柔和磨砂（shading=false，文字不被拉成波浪），折射只给选中液滴。
        Modifier.glassPanel(
            backdrop = requireNotNull(backdrop),
            shape = GlassShape(cornerRadius = 32.dp),
            style = liquidGlassStyle(darkGlass),
            material = liquidGlassMaterial(darkGlass),
            stroke = liquidGlassStroke(darkGlass, big = false),
            shading = false,
            shadow = GlassShadows.Regular
        )
    } else {
        Modifier
            .shadow(
                elevation = if (glass) 26.dp else 6.dp,
                shape = shape,
                clip = false,
                ambientColor = if (darkGlass) Color(0x1E000000) else Color(0x1A000000),
                spotColor = if (darkGlass) Color(0x38000000) else Color(0x2E000000)
            )
            .clip(shape)
            .background(
                Brush.verticalGradient(
                    listOf(
                        if (glass) Color.White.copy(alpha = 0.24f) else glassBase.copy(alpha = 0.96f),
                        if (glass) glassBase.copy(alpha = 0.14f) else glassBase.copy(alpha = 0.96f)
                    )
                )
            )
    }

    Box(
        modifier = modifier
            // 先夹住上限再 fillMaxWidth：手机不变，平板/横屏下胶囊不会被拉到整屏宽
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .height(64.dp)
            // 按压/滑动时整栏做轻微跟随膨胀（约 2%），选中胶囊再放大得更多。
            .graphicsLayer {
                val s = 1f + (dropletState.scaleX - 1f) * 0.22f
                scaleX = s
                scaleY = s
            }
            .then(barModifier)
    ) {
        if (glass && !realGlass) {
            // 低版本降级：薄玻璃着色与顶部柔光，不调用任何 RenderEffect。
            Box(
                Modifier
                    .matchParentSize()
                    .drawBehind {
                        drawRect(
                            Brush.verticalGradient(
                                listOf(
                                    if (darkGlass) Color.White.copy(alpha = 0.16f) else Color.White.copy(alpha = 0.22f),
                                    if (darkGlass) Color.White.copy(alpha = 0.06f) else glassBase.copy(alpha = 0.15f)
                                )
                            )
                        )
                    }
            )
            Box(
                Modifier
                    .matchParentSize()
                    .drawBehind {
                        drawRect(
                            Brush.verticalGradient(
                                listOf(
                                    Color.White.copy(alpha = if (darkGlass) 0.22f else 0.72f),
                                    Color.Transparent
                                ),
                                startY = 0f,
                                endY = size.height
                            )
                        )
                    }
            )
        }

        // 选中项在整条胶囊之上再叠一颗更亮的凸起液玻。
        var rowSize by remember { mutableStateOf(IntSize.Zero) }
        var rowPosInBar by remember { mutableStateOf(Offset.Zero) }
        var dragIndex by remember { mutableStateOf<Int?>(null) }
        // 交互光斑的横向位置（栏内像素）；NaN 表示当前没有按压，光斑落回胶囊中心
        var highlightX by remember { mutableFloatStateOf(Float.NaN) }
        val activeIndex = dragIndex ?: selectedIndex

        // 外部选中变化驱动液滴：首帧吸附，之后动画；拖动中忽略，避免被页面切换拽走
        LaunchedEffect(Unit) { dropletState.snapToIndex(dropletScope, selectedIndex) }
        LaunchedEffect(selectedIndex) { dropletState.animateToIndex(dropletScope, selectedIndex) }

        // 同一颗胶囊负责静止、按压和滑动：没有静止胶囊 / 活动液滴两套绘制互相接管。
        // 图标始终在上方 crisp 绘制，胶囊只负责页面透镜与玻璃高光。
        if (rowSize.width > 0) {
            DropletOverlay(
                state = dropletState,
                tabCount = items.size,
                rowSize = rowSize,
                rowPosInBar = rowPosInBar,
                shape = shape,
                glass = glass,
                capsuleAlpha = if (level == GlassLevel.ENHANCED) 1f else 0.7f,
                accent = scheme.primary,
                surfaceTint = scheme.surface,
                backdrop = if (realGlass) backdrop else null,
                canRefract = canRefract,
                highlightX = highlightX.takeIf { !it.isNaN() },
            )
        }

        // 4) 整栏描边：画在所有玻璃层之上，边界才清晰
        Box(
            Modifier
                .matchParentSize()
                .drawBehind {
                    val strokeW = with(density) { 1.dp.toPx() }
                    val radius = (minOf(size.width, size.height) - strokeW) * 0.5f
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            if (glass) {
                                listOf(
                                    Color.White.copy(alpha = if (darkGlass) 0.55f else 0.94f),
                                    Color.White.copy(alpha = if (darkGlass) 0.14f else 0.32f)
                                )
                            } else {
                                listOf(
                                    scheme.surfaceContainer.copy(alpha = 0.9f),
                                    scheme.surfaceContainer.copy(alpha = 0.9f)
                                )
                            }
                        ),
                        topLeft = Offset(strokeW / 2f, strokeW / 2f),
                        size = Size(size.width - strokeW, size.height - strokeW),
                        cornerRadius = CornerRadius(radius),
                        style = Stroke(strokeW)
                    )
                }
        )

        // tab 行：真实图标 crisp 绘制，不做离屏录制
        Row(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { rowPosInBar = it.positionInParent() }
                .onSizeChanged { rowSize = it }
                .then(
                    // 单一手势源：tap 与 horizontal drag 统一处理，彻底消除两套手势抢事件的顿挫
                    if (rowSize.width > 0) {
                        Modifier.pointerInput(items.size, rowSize.width) {
                            // 该 Compose 发行版未公开 awaitEachGesture / awaitFirstDown，
                            // 用「每手势一个新 AwaitPointerEventScope」等价实现，单一手势源
                            // 统一处理 tap 与 horizontal drag，根除两套手势抢事件的顿挫。
                            while (true) {
                                awaitPointerEventScope {
                                    val tabWidth = rowSize.width.toFloat() / items.size
                                    val touchSlop = viewConfiguration.touchSlop
                                    // scope 内首个事件即按下指针
                                    val down = awaitPointerEvent().changes.firstOrNull()
                                        ?: return@awaitPointerEventScope
                                    if (!down.pressed) return@awaitPointerEventScope
                                    val downX = down.position.x
                                    val downY = down.position.y
                                    val downIndex = (downX / tabWidth)
                                        .toInt().coerceIn(0, items.size - 1)
                                    dropletState.onPress(dropletScope, downIndex)
                                    highlightX = downX
                                    var dragging = false
                                    var lastX = downX
                                    var lastT = down.uptimeMillis
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull() ?: break
                                        if (event.type == PointerEventType.Move) {
                                            val x = change.position.x
                                            highlightX = x
                                            val dx = x - downX
                                            val dy = change.position.y - downY
                                            if (!dragging) {
                                                when {
                                                    abs(dx) > touchSlop && abs(dx) > abs(dy) -> {
                                                        dragging = true
                                                    }
                                                    abs(dy) > touchSlop -> {
                                                        // 纵向交给页面滚动，不抢占、不切页
                                                        highlightX = Float.NaN
                                                        dropletState.onReleaseTap(dropletScope)
                                                        return@awaitPointerEventScope
                                                    }
                                                }
                                            }
                                            if (dragging) {
                                                change.consume()
                                                val value = downIndex + (x - downX) / tabWidth
                                                val now = change.uptimeMillis
                                                val dt = (now - lastT) / 1000f
                                                val vel = if (dt > 0f) ((x - lastX) / tabWidth) / dt else 0f
                                                lastX = x
                                                lastT = now
                                                dragIndex = value.roundToInt()
                                                    .coerceIn(0, items.size - 1)
                                                dropletState.onDrag(
                                                    dropletScope, value,
                                                    vel
                                                )
                                            }
                                        } else {
                                            // Release / Cancel：结束本次手势
                                            highlightX = Float.NaN
                                            if (dragging) {
                                                val nearest = (dragIndex
                                                    ?: dropletState.position.roundToInt())
                                                    .coerceIn(0, items.size - 1)
                                                val settle = dropletState.onReleaseToIndex(dropletScope, nearest)
                                                dragIndex = null
                                                if (settle != selectedIndex) {
                                                    dropletState.markGestureSelection(settle)
                                                }
                                                onSelect(settle)
                                            } else {
                                                dragIndex = null
                                                dropletState.onReleaseTap(dropletScope)
                                                if (downIndex != selectedIndex) {
                                                    dropletState.markGestureSelection(downIndex)
                                                }
                                                onSelect(downIndex)
                                            }
                                            return@awaitPointerEventScope
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        Modifier
                    }
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceEvenly
        ) {
            items.forEachIndexed { index, item ->
                val selected = index == activeIndex
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .padding(vertical = 4.dp)
                ) {
                    Column(
                        modifier = Modifier.matchParentSize(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Icon(
                            imageVector = item.icon,
                            contentDescription = item.label,
                            tint = if (selected) scheme.primary else scheme.onSurfaceVariantSummary,
                            modifier = Modifier.size(23.dp)
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = item.label,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                            color = if (selected) scheme.primary else scheme.onSurfaceVariantSummary
                        )
                    }
                }
            }
        }
    }
}

/**
 * 唯一选中胶囊：静止、按压与拖拽始终由这里绘制。
 *
 * 静止时画清晰的页面透镜与玻璃膜，不附加 shader；按压后才启用低模糊折射。
 */
@Composable
private fun DropletOverlay(
    state: DropletBarState,
    tabCount: Int,
    rowSize: IntSize,
    rowPosInBar: Offset,
    shape: RoundedCornerShape,
    glass: Boolean,
    capsuleAlpha: Float,
    accent: Color,
    surfaceTint: Color,
    backdrop: Backdrop?,
    canRefract: Boolean,
    highlightX: Float?,
) {
    val density = LocalDensity.current
    val darkGlass = surfaceTint.luminance() < 0.35f
    val highlightFactor = if (darkGlass) 0.35f else 1f
    val borderFactor = if (darkGlass) 0.6f else 1f
    val tabWidth = if (tabCount > 0) rowSize.width.toFloat() / tabCount else 0f
    val hInset = with(density) { GlassSpringSpec.CAPSULE_H_INSET_DP.dp.toPx() }
    val vInset = with(density) { GlassSpringSpec.CAPSULE_V_INSET_DP.dp.toPx() }
    val dropletW = tabWidth - hInset * 2f
    val dropletH = rowSize.height.toFloat() - vInset * 2f
    val realGlass = glass && backdrop != null && LiquidGlass.realGlassSupported
    // 交互光斑：把栏内的手指位置换算成胶囊内的横向坐标；无按压时落在胶囊中心
    val highlightLocalX = highlightX?.let { x ->
        x - (rowPosInBar.x + tabWidth * (state.position + 0.5f) - dropletW / 2f)
    } ?: (dropletW / 2f)

    val dropletModifier = if (realGlass) {
        // 液滴只保留轻量折射，不叠官方 Motion 材质与投影，避免浅色主题整片混成黑圈
        Modifier.glassPanel(
            backdrop = requireNotNull(backdrop),
            shape = GlassShape(cornerRadius = 32.dp),
            style = liquidGlassStyle(darkGlass),
            alpha = capsuleAlpha,
            shading = canRefract,
            shadow = null
        )
    } else {
        Modifier
            .shadow(
                elevation = 20.dp,
                shape = shape,
                clip = false,
                ambientColor = if (darkGlass) Color(0x14000000) else Color(0x22000000),
                spotColor = if (darkGlass) Color(0x24000000) else Color(0x42000000)
            )
            .clip(shape)
            .drawBehind {
                val p = state.progress
                drawRect(surfaceTint.copy(alpha = if (glass) 0.16f else 0.12f * capsuleAlpha))
                drawRect(
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = (if (darkGlass) 0.42f else 1.00f) * capsuleAlpha * highlightFactor),
                            accent.copy(alpha = 0.06f * capsuleAlpha),
                            Color.White.copy(alpha = (if (darkGlass) 0.22f else 0.90f) * capsuleAlpha * highlightFactor)
                        )
                    )
                )
                if (glass && p > 0f) {
                    drawRect(surfaceTint.copy(alpha = 0.10f * p))
                    drawRect(Color.White.copy(alpha = 0.16f * p * highlightFactor))
                    drawRect(
                        Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.36f * p * highlightFactor),
                                Color.Transparent
                            ),
                            startY = 0f,
                            endY = size.height * 0.55f
                        )
                    )
                    // 低版本补光：没有着色器时用跟随手指位置的径向白光代替真实光斑
                    drawRect(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = 0.30f * p * highlightFactor),
                                Color.Transparent
                            ),
                            center = Offset(highlightLocalX, size.height * 0.5f),
                            radius = size.height * 1.5f
                        )
                    )
                }
                val strokeW = with(density) { 1.dp.toPx() }
                val radius = (minOf(size.width, size.height) - strokeW) * 0.5f
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = 1.0f * capsuleAlpha * borderFactor),
                            Color.White.copy(alpha = (0.12f + 0.12f * p) * capsuleAlpha * borderFactor)
                        )
                    ),
                    topLeft = Offset(strokeW / 2f, strokeW / 2f),
                    size = Size(size.width - strokeW, size.height - strokeW),
                    cornerRadius = CornerRadius(radius),
                    style = Stroke(strokeW)
                )
            }
    }

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .graphicsLayer {
                    val centerX = rowPosInBar.x + tabWidth * (state.position + 0.5f)
                    val centerY = rowPosInBar.y + rowSize.height / 2f
                    translationX = centerX - dropletW / 2f
                    translationY = centerY - dropletH / 2f
                    scaleX = state.scaleX * (1f + state.stretch)
                    scaleY = state.scaleY * (1f - abs(state.stretch) * 0.5f)
                }
                .size(
                    with(density) { dropletW.toDp() },
                    with(density) { dropletH.toDp() }
                )
                .then(dropletModifier)
        ) {
            if (realGlass) {
                // 清晰的浅色玻璃面盖在采样层上；只留微弱折射，不让底层暗色决定胶囊颜色
                Box(
                    Modifier.matchParentSize().clip(shape).drawBehind {
                        val p = state.progress
                        val corner = CornerRadius(minOf(size.width, size.height) * 0.5f)
                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                if (darkGlass) {
                                    listOf(
                                        Color.White.copy(alpha = 0.18f * capsuleAlpha),
                                        accent.copy(alpha = 0.06f * capsuleAlpha),
                                        Color.White.copy(alpha = 0.12f * capsuleAlpha)
                                    )
                                } else {
                                    listOf(
                                        Color.White.copy(alpha = 0.90f * capsuleAlpha),
                                        accent.copy(alpha = 0.04f * capsuleAlpha),
                                        Color.White.copy(alpha = 0.84f * capsuleAlpha)
                                    )
                                }
                            ),
                            cornerRadius = corner
                        )
                        if (p > 0f) {
                            // 真实玻璃面也叠一层跟随手指的径向光斑；放在浅亮面之上才看得出位置
                            drawRoundRect(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = 0.34f * p * highlightFactor),
                                        Color.Transparent
                                    ),
                                    center = Offset(highlightLocalX, size.height * 0.5f),
                                    radius = size.height * 1.5f
                                ),
                                cornerRadius = corner
                            )
                        }
                        val strokeW = with(density) { 1.dp.toPx() }
                        drawRoundRect(
                            brush = Brush.verticalGradient(
                                listOf(
                                    Color.White.copy(alpha = 0.96f * capsuleAlpha * borderFactor),
                                    Color.White.copy(alpha = 0.30f * capsuleAlpha * borderFactor),
                                    Color(0xFFB8C4D4).copy(alpha = 0.34f * capsuleAlpha * borderFactor)
                                )
                            ),
                            topLeft = Offset(strokeW / 2f, strokeW / 2f),
                            size = Size(size.width - strokeW, size.height - strokeW),
                            cornerRadius = CornerRadius((corner.x - strokeW / 2f).coerceAtLeast(0f)),
                            style = Stroke(strokeW)
                        )
                    }
                )
            }
        }
    }
}

/**
 * 独立液玻胶囊：分类标签、排序芯片等选中态统一使用。
 *
 * 观感与底栏选中液滴一致——背景磨砂 + 边缘轻微折射 + 亮边 + 柔和投影 + 浅亮玻璃面，
 * 但不参与底栏的拖拽/缩放。设备不支持真玻璃（无采样源、Android 12 以下）时
 * 降级为半透明白胶囊 + 细描边。
 */
@Composable
fun GlassCapsule(
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
    content: @Composable RowScope.() -> Unit
) {
    val context = LocalContext.current
    LaunchedEffect(context) { LiquidGlass.ensureLoaded(context) }
    val level = LiquidGlass.effectiveLevel
    val backdrop = LocalLiquidGlassBackdrop.current
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.35f
    val realGlass = level != GlassLevel.OFF && backdrop != null && LiquidGlass.realGlassSupported
    val canRefract = level == GlassLevel.ENHANCED
    val shape = remember { RoundedCornerShape(percent = 50) }

    val capsuleModifier = if (realGlass) {
        // 官方管线：背景磨砂 + 边缘光照；不画投影（标签间距小，投影会被行边界裁掉）
        Modifier.glassPanel(
            backdrop = requireNotNull(backdrop),
            shape = GlassShape(cornerRadius = 24.dp),
            style = liquidGlassStyle(dark),
            material = liquidGlassMaterial(dark),
            stroke = liquidGlassStroke(dark, big = false),
            shading = canRefract,
            shadow = null
        )
    } else {
        Modifier
            .shadow(
                elevation = 6.dp,
                shape = shape,
                clip = false,
                ambientColor = Color(0x14000000),
                spotColor = Color(0x20000000)
            )
            .clip(shape)
            .background(Color.White.copy(alpha = if (dark) 0.10f else 0.55f), shape)
            .border(1.dp, Color.White.copy(alpha = if (dark) 0.18f else 0.65f), shape)
    }

    Row(
        modifier = modifier.then(capsuleModifier).padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        content = content
    )
}

/**
 * 列表项 / 正文卡片的玻璃底色。
 *
 * 这类卡片数量多（日志、好友统计、条款条目），逐张做模糊开销过大，因此只跟随开关取色：
 * 开启时为半透明渐变，关闭时为原本的 surfaceContainer。
 */
@Composable
fun liquidGlassCardBrush(): Brush {
    val context = LocalContext.current
    LaunchedEffect(context) { LiquidGlass.ensureLoaded(context) }
    val level = LiquidGlass.effectiveLevel
    val glass = level != GlassLevel.OFF
    val spec = LiquidGlass.cardSpec(level)
    val scheme = MiuixTheme.colorScheme
    return remember(level, scheme) {
        val dark = scheme.surface.luminance() < 0.35f
        val glassBase = LiquidGlass.glassSurface(dark)
        if (glass) {
            Brush.verticalGradient(
                listOf(
                    glassBase.copy(alpha = spec.surfaceTop),
                    glassBase.copy(alpha = spec.surfaceBottom)
                )
            )
        } else {
            Brush.verticalGradient(listOf(scheme.surfaceContainer, scheme.surfaceContainer))
        }
    }
}

/**
 * 配置页里展开弹出的输入框统一取色：与页面同色调的中性玻璃底，
 * 不再使用 Miuix 默认的 secondaryContainer（亮色下会出现的淡紫块）。
 */
@Composable
internal fun liquidTextFieldColors(): TextFieldColors {
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.35f
    val fill = scheme.onSurface
        .copy(alpha = if (dark) 0.06f else 0.015f)
        .compositeOver(scheme.surface)
    // 边框也用中性灰：默认的 primary 会在展开输入时出现一圈蓝色，和玻璃风格冲突
    return TextFieldDefaults.textFieldColors(
        backgroundColor = fill,
        labelColor = scheme.onSurfaceVariantSummary,
        borderColor = scheme.onSurface.copy(alpha = if (dark) 0.30f else 0.12f)
    )
}

/**
 * 顶部搜索栏的液态玻璃外观。
 *
 * 输入区使用 BasicTextField，玻璃底色、镜面高光与描边全部由同一个圆角容器绘制，
 * 避免 Miuix TextField 自绘 squircle 与外层圆角叠加产生内嵌色块。
 */
@Composable
fun LiquidGlassSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
) {
    val scheme = MiuixTheme.colorScheme
    val dark = scheme.surface.luminance() < 0.35f
    val shape = remember { RoundedCornerShape(16.dp) }
    // 与配置页搜索框完全一致：使用不透明玻璃基底，避免叠在玻璃头上时透出内层色块。
    val fill = scheme.onSurface
        .copy(alpha = if (dark) 0.06f else 0.015f)
        .compositeOver(scheme.surface)
    Box(
        modifier = modifier
            .shadow(
                elevation = 10.dp,
                shape = shape,
                clip = false,
                ambientColor = if (dark) Color(0x12000000) else Color(0x16000000),
                spotColor = if (dark) Color(0x20000000) else Color(0x22000000)
            )
            .clip(shape)
            .background(fill, shape)
            .drawBehind {
                drawRect(
                    Brush.verticalGradient(
                        listOf(
                            Color.White.copy(alpha = if (dark) 0.10f else 0.24f),
                            Color.Transparent
                        ),
                        startY = 0f,
                        endY = size.height * 0.55f
                    )
                )
            }
            .border(
                width = 1.dp,
                brush = Brush.verticalGradient(
                    if (dark) {
                        listOf(Color.White.copy(alpha = 0.55f), Color.White.copy(alpha = 0.16f))
                    } else {
                        listOf(
                            scheme.onSurface.copy(alpha = 0.12f),
                            scheme.onSurface.copy(alpha = 0.06f)
                        )
                    }
                ),
                shape = shape
            )
    ) {
        Row(
            Modifier.fillMaxWidth().height(52.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            leadingIcon?.invoke()
            // 不使用 Miuix TextField 的自绘 squircle 背景，彻底消除输入框内右侧/圆角色块。
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                modifier = Modifier
                    .weight(1f)
                    .padding(start = if (leadingIcon != null) 8.dp else 16.dp),
                textStyle = MiuixTheme.textStyles.body2.copy(
                    fontSize = 16.sp,
                    color = scheme.onSurface
                ),
                singleLine = true,
                cursorBrush = SolidColor(scheme.primary),
                decorationBox = { innerTextField ->
                    Box(contentAlignment = Alignment.CenterStart) { innerTextField() }
                }
            )
            trailingIcon?.invoke()
        }
    }
}
