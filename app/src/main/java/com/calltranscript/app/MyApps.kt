package com.calltranscript.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.json.JSONArray
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * 我的软件（照 DM 的 MyApps）：serven918 开发的软件，每个带图标；整块点一下就直接下载这个软件最新的安装包。
 * DM 的软件在 serven918/download-manager 的 release 文件夹；DM通话记录文案在本仓库的 apk 文件夹。
 */
object MyApps {
    /** 图标, 名字, 手机/电脑, 介绍, 安装包名字前缀, 后缀（null = 本软件） */
    data class App(val icon: Int, val name: String, val device: String, val desc: String, val prefix: String?, val ext: String,
                   val repo: String = DM_REPO)

    /** 顺序（用户 12-23 要求）：正在用的放最上面，DM通话记录文案、DM文件管理器放最下面 */
    val apps = listOf(
        App(R.mipmap.ic_launcher, "DM通话记录文案", "手机", "通话录音自动识别成文字，其他语言翻译成中文，中文翻译成韩文", null, "apk"),
        App(R.drawable.dm_download, "DM download", "手机", "单独的下载器：多线程下载、断点续传、静音模式、m3u8", "DM-download-", "apk"),
        App(R.drawable.dm_browser, "DM browser", "手机", "单独的浏览器：网页视频检测、一键下载、广告拦截、整页翻译", "DM-browser-", "apk"),
        App(R.drawable.dm_player, "DM player", "手机", "单独的播放器：连续剧自动归组、看过记录、隐藏视频、快传", "DM-player-", "apk"),
        App(R.drawable.dm_pc_dm, "DM download", "电脑", "多线程下载：网页视频一键下载、断点续传、m3u8、浏览器扩展", "DM-Setup-", "exe"),
        App(R.drawable.dm_pc_player, "DM player", "电脑", "视频播放器 + 浏览器：常见格式都能放，网页视频直接播放", "DM-player-Setup-", "exe"),
        App(R.drawable.dmfm_fg, "DM文件管理器", "手机", "文件管理、压缩包、清理、电脑连接：用电脑浏览器管理手机文件", "DM-files-", "apk", FM_REPO),
    )

    private const val DM_REPO = "serven918/dm-release"   // DM 的公开下载仓库（download-manager 是私有的）
    private const val FM_REPO = "serven918/dm-file-manager"
    const val DM_RELEASE_PAGE = "https://github.com/serven918/dm-release/tree/main/release"

    /** 在 release 文件夹里找最新的安装包，返回直接下载地址；找不到返回 null */
    private fun findRelease(repo: String, prefix: String, ext: String): String? = runCatching {
        val c = URL("https://api.github.com/repos/$repo/contents/release?ref=main&t=${System.currentTimeMillis()}")
            .openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 20_000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        val arr = JSONArray(c.inputStream.bufferedReader().use { it.readText() })
        val re = Regex("^" + Regex.escape(prefix) + "(\\d+\\.\\d+\\.\\d+)\\." + ext + "$")
        var best: String? = null; var name: String? = null
        for (i in 0 until arr.length()) {
            val n = arr.getJSONObject(i).optString("name")
            val m = re.find(n) ?: continue
            if (best == null || Updater.cmp(m.groupValues[1], best) > 0) { best = m.groupValues[1]; name = n }
        }
        name?.let { "https://github.com/$repo/raw/main/release/$it" }
    }.getOrNull()

    fun download(ctx: Context, app: App) {
        if (app.prefix == null) {           // 本软件：直接走检查更新
            Updater.check(ctx)
            Toast.makeText(ctx, "正在检查DM通话记录文案的新版本…", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(ctx, "正在下载 ${app.name}（${app.device}）…", Toast.LENGTH_SHORT).show()
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        thread(name = "myapps") {
            val url = findRelease(app.repo, app.prefix, app.ext)
            AppLog.w("我的软件：下载 ${app.name}（${app.device}）→ ${url ?: "没找到，打开下载页"}")
            main.post {
                runCatching {
                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url ?: "https://github.com/${app.repo}/tree/main/release"))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
        }
    }
}

@Composable
fun MyAppsDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    Dialog(onDismissRequest = onDismiss) {
        Surface(Modifier.fillMaxWidth().heightIn(max = 640.dp), shape = RoundedCornerShape(22.dp), color = Ui.Card) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("我的软件", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Ui.Ink, modifier = Modifier.weight(1f))
                    Box(Modifier.size(36.dp).clip(CircleShape).background(Ui.Chip).clickable(onClick = onDismiss),
                        contentAlignment = Alignment.Center) { Text("✕", fontSize = 16.sp, color = Ui.Sub) }
                }
                Text("都是 serven918 开发的，免费无广告，下载页里总是最新版。", fontSize = 13.sp, color = Ui.Sub,
                    modifier = Modifier.padding(top = 8.dp, bottom = 4.dp))
                for (app in MyApps.apps) {
                    val me = app.prefix == null
                    val green = Color(0xFF22C55E)
                    Row(Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp))
                        .background(if (me) green.copy(alpha = 0.12f) else Ui.Chip)
                        .then(if (me) Modifier.border(1.dp, green, RoundedCornerShape(14.dp)) else Modifier)
                        .clickable { onDismiss(); MyApps.download(ctx, app) }
                        .padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        when {
                            me -> AppIcon(44.dp)
                            app.icon == R.drawable.dmfm_fg -> Box(Modifier.size(44.dp).clip(RoundedCornerShape(11.dp)).background(Color(0xFF0E5A47))) {
                                Image(painterResource(app.icon), null, Modifier.fillMaxSize()) }
                            else -> Image(painterResource(app.icon), null, Modifier.size(44.dp))
                        }
                        Column(Modifier.weight(1f).padding(start = 10.dp)) {
                            androidx.compose.material3.Text(app.name, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = Ui.Ink,
                                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                            Text(app.desc, fontSize = 12.sp, color = Ui.Sub, lineHeight = 16.sp, modifier = Modifier.padding(top = 3.dp))
                        }
                        // 右边：手机 / 电脑（或「正在用」）+ 下载按钮
                        Column(Modifier.padding(start = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(if (me) "正在用" else app.device, fontSize = 10.sp, maxLines = 1, softWrap = false,
                                color = if (me) Color.White else Ui.Sub,
                                modifier = Modifier.clip(RoundedCornerShape(20.dp))
                                    .background(if (me) green else Ui.Line).padding(horizontal = 7.dp, vertical = 1.dp))
                            Text(if (me) "更新" else "下载", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Ui.Primary,
                                maxLines = 1, softWrap = false,
                                modifier = Modifier.padding(top = 6.dp).border(1.dp, Ui.Primary, RoundedCornerShape(16.dp))
                                    .padding(horizontal = 12.dp, vertical = 4.dp))
                        }
                    }
                }
            }
        }
    }
}
