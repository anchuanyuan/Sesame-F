package io.github.daqinshihuang.sesame.ui.miuix

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import io.github.daqinshihuang.sesame.data.TokenConfig
import io.github.daqinshihuang.sesame.ui.HostBridge
import io.github.daqinshihuang.sesame.util.ToastUtil
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

class MiuixExtensionsActivity : MiuixBaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setAppContent {
            ExtensionsScreen(this)
        }
    }

    /**
     * 扩展页的受限通道：这里只做「翻译」，白名单在宿主侧（forestQuery 7 个、walkPath 3 个 method），
     * 传什么都退不成任意 method + data 的旧 rpctest
     */
    fun sendItemsBroadcast(type: String, method: String, data: String?) {
        when (type) {
            "antForest" -> HostBridge.send(this, "forestQuery", null, method, data, false)
            "setCustomWalkPathIdList" ->
                HostBridge.send(this, "walkPath", null, "addCustomWalkPathId", data, false)
            "setCustomWalkPathIdQueue" ->
                HostBridge.send(this, "walkPath", null, method, data, false)
            else -> ToastUtil.show(this, "未知的扩展请求：$type")
        }
    }
}

@Composable
fun ExtensionsScreen(activity: MiuixExtensionsActivity) {
    val context = LocalContext.current
    var showDishDialog by remember { mutableStateOf(false) }
    var inputMode by remember { mutableStateOf<String?>(null) }
    var inputText by remember { mutableStateOf("") }

    Scaffold(
        topBar = {
            LogTopBar(
                title = "扩展功能",
                onBack = { activity.finish() }
            )
        },
        containerColor = MiuixTheme.colorScheme.surface
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(padding)
                .padding(horizontal = 16.dp, vertical = 8.dp)
        ) {
            SmallTitle(text = "森林查询")
            CardColumn {
                val forestButtons = listOf(
                    "查询浇水列表" to ("antForest" to "getWateredItems"),
                    "查询被浇列表" to ("antForest" to "getWateringItems"),
                    "查询古树列表" to ("antForest" to "getTreeItems"),
                    "查询新古树" to ("antForest" to "getNewTreeItems"),
                    "查询区域古树" to ("antForest" to "queryAreaTrees"),
                    "查询可解锁古树" to ("antForest" to "getUnlockTreeItems"),
                    "填入浇水好友" to ("antForest" to "fillWateredFriendList")
                )
                forestButtons.forEach { (label, pair) ->
                    ArrowPreference(
                        title = label,
                        onClick = {
                            activity.sendItemsBroadcast(pair.first, pair.second, null)
                            ToastUtil.show(context, "已发送查询请求，请在森林日志查看结果！")
                        }
                    )
                }
            }
            Spacer(Modifier.height(12.dp))

            SmallTitle(text = "自定义走路路径")
            CardColumn {
                ArrowPreference(
                    title = "设置自定义走路路径(list)",
                    onClick = { inputMode = "list"; inputText = "" }
                )
                ArrowPreference(
                    title = "设置自定义走路路径(queue)",
                    onClick = { inputMode = "queue"; inputText = "" }
                )
            }
            Spacer(Modifier.height(12.dp))

            SmallTitle(text = "助手")
            CardColumn {
                ArrowPreference(
                    title = "AI 助手",
                    summary = "自然语言问答、功能开关控制与能量总结",
                    onClick = { context.startActivity(Intent(context, MiuixAIChatActivity::class.java)) }
                )
            }
            Spacer(Modifier.height(12.dp))

            SmallTitle(text = "其他")
            CardColumn {
                ArrowPreference(
                    title = "清空光盘行动图片",
                    onClick = { showDishDialog = true }
                )
                ArrowPreference(
                    title = "配置云备份",
                    summary = "WebDAV 每日自动备份任务配置、能量统计、趋势历史到自己的网盘",
                    onClick = { context.startActivity(Intent(context, MiuixCloudBackupActivity::class.java)) }
                )
            }

            if (showDishDialog) {
                ConfirmDialog(
                    title = "清空光盘行动图片",
                    text = "确认清空 ${TokenConfig.getDishImageCount()} 组光盘行动图片？",
                    onConfirm = {
                        showDishDialog = false
                        if (TokenConfig.clearDishImage()) {
                            ToastUtil.show(context, "光盘行动图片清空成功")
                        } else {
                            ToastUtil.show(context, "光盘行动图片清空失败")
                        }
                    },
                    onDismiss = { showDishDialog = false }
                )
            }

            if (inputMode != null) {
                Dialog(onDismissRequest = { inputMode = null }) {
                    val dialogShape = RoundedCornerShape(16.dp)
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .shadow(20.dp, dialogShape, clip = false)
                            .background(MiuixTheme.colorScheme.surface, dialogShape)
                            // 与确认框一致：加深边缘，避免白底弹窗边界发虚
                            .border(1.dp, MiuixTheme.colorScheme.onSurface.copy(alpha = 0.12f), dialogShape)
                            .padding(16.dp)
                    ) {
                        Column {
                            Text(
                                if (inputMode == "list") "设置自定义走路路径(list)" else "设置自定义走路路径(queue)",
                                color = MiuixTheme.colorScheme.onBackground
                            )
                            Spacer(Modifier.height(8.dp))
                            TextField(
                                value = inputText,
                                onValueChange = { inputText = it },
                                label = "路径ID",
                                colors = liquidTextFieldColors(),
                                modifier = Modifier.fillMaxWidth()
                            )
                            Spacer(Modifier.height(8.dp))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                if (inputMode == "queue") {
                                    TextButton(text = "清空队列", onClick = {
                                        activity.sendItemsBroadcast("setCustomWalkPathIdQueue", "clearCustomWalkPathIdQueue", null)
                                        inputMode = null
                                    })
                                    Spacer(Modifier.width(8.dp))
                                }
                                TextButton(text = "添加", onClick = {
                                    val text = inputText.trim()
                                    if (inputMode == "list") {
                                        activity.sendItemsBroadcast("setCustomWalkPathIdList", "addCustomWalkPathId", text)
                                    } else {
                                        activity.sendItemsBroadcast("setCustomWalkPathIdQueue", "addCustomWalkPathIdQueue", text)
                                    }
                                    inputMode = null
                                })
                            }
                        }
                    }
                }
            }
        }
    }
}