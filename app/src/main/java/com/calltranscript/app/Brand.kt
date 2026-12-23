package com.calltranscript.app

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

/**
 * 手机品牌适配：三星 + 国内主流品牌（小米/红米、华为、荣耀、OPPO、一加、真我、vivo/iQOO、魅族）。
 *  - 怎么打开系统自带的自动通话录音
 *  - 自启动 / 后台运行设置页在哪里（各家系统不同）
 */
enum class Brand(val label: String) {
    SAMSUNG("三星"), XIAOMI("小米 / 红米"), HUAWEI("华为"), HONOR("荣耀"),
    OPPO("OPPO"), ONEPLUS("一加"), REALME("真我 realme"), VIVO("vivo / iQOO"),
    MEIZU("魅族"), OTHER("其他品牌");

    companion object Helpers {
        val current: Brand by lazy {
            val m = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
            when {
                "samsung" in m -> SAMSUNG
                "xiaomi" in m || "redmi" in m || "poco" in m -> XIAOMI
                "honor" in m -> HONOR
                "huawei" in m -> HUAWEI
                "oneplus" in m -> ONEPLUS
                "realme" in m -> REALME
                "oppo" in m -> OPPO
                "vivo" in m || "iqoo" in m -> VIVO
                "meizu" in m -> MEIZU
                else -> OTHER
            }
        }

        fun openAppDetails(ctx: Context) {
            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        fun ignoringBatteryOptimizations(ctx: Context): Boolean = runCatching {
            ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)
        }.getOrDefault(true)   // 个别系统查询失败时，不提示也不闪退

        /** 弹出系统对话框：允许本 App 不受电池优化限制 */
        @SuppressLint("BatteryLife")
        fun requestIgnoreBatteryOptimizations(ctx: Context) {
            val i = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { ctx.startActivity(i) }.isFailure) {
                runCatching {
                    ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure { openAppDetails(ctx) }
            }
        }
    }

    /** 打开自动通话录音的方法（各品牌菜单名可能因系统版本略有不同） */
    val recordingHelp: String
        get() = when (this) {
            SAMSUNG -> "电话 → 右上角 ⋮ → 设置 → 录音通话 → 自动录音通话 → 所有通话\n" +
                "（韩文系统：전화 → ⋮ → 설정 → 통화 녹음 → 자동 통화 녹음）"
            XIAOMI -> "电话 → 右上角 ⋮ 或「设置」→ 通话录音 → 打开「自动录音」→ 选「所有通话」\n" +
                "录音一般保存在「MIUI/sound_recorder/call_rec」"
            HUAWEI -> "电话（拨号）→ 右上角 ⋮ → 设置 → 通话自动录音 → 打开，选「所有通话」\n" +
                "录音一般保存在「Sounds/CallRecord」"
            HONOR -> "电话 → 右上角 ⋮ → 设置 → 通话自动录音 → 打开，选「所有通话」\n" +
                "录音一般保存在「Sounds/CallRecord」或「Recordings」"
            OPPO, ONEPLUS, REALME -> "电话 → 右上角 ⋮ → 设置 → 通话录音 → 打开「自动录音」→ 选「所有通话」\n" +
                "录音一般保存在「Recordings/Call」或「Music/Recordings/Call Recordings」"
            VIVO -> "电话 → 右上角「设置」→ 通话录音 → 打开「自动录音」→ 选「所有通话」\n" +
                "录音一般保存在「Recordings/Record/Call」或「Record/Call」"
            MEIZU -> "电话 → 设置 → 通话录音 → 打开「自动录音」\n录音一般保存在「Recorder/call」"
            OTHER -> "在「电话」App 的设置里找「通话录音 / 自动录音」并打开，选「所有通话」"
        }

    /** 为了挂断后能及时自动运行，需要在系统里允许的设置 */
    val backgroundHelp: String
        get() = when (this) {
            SAMSUNG -> "设置 → 电池 → 后台使用限制 → 把本 App 加入「从不休眠的应用」；\n" +
                "设置 → 应用 → DM通话记录文案 → 电池 → 选「不受限制」"
            XIAOMI -> "安全中心 → 应用管理 → 权限 → 自启动 → 打开本 App；\n" +
                "设置 → 应用设置 → DM通话记录文案 → 省电策略 → 选「无限制」"
            HUAWEI, HONOR -> "设置 → 应用 → 应用启动管理 → 找到本 App，关闭「自动管理」，\n" +
                "然后打开「允许自启动」「允许关联启动」「允许后台活动」"
            OPPO, ONEPLUS, REALME -> "设置 → 应用 → 自启动管理 → 打开本 App；\n" +
                "设置 → 电池 → 更多设置 / 应用耗电管理 → 本 App → 允许后台运行"
            VIVO -> "i 管家 → 应用管理 → 权限管理 → 自启动 → 打开本 App；\n" +
                "设置 → 电池 → 后台耗电管理 → 本 App → 允许后台高耗电"
            MEIZU -> "手机管家 → 权限管理 → 后台管理 → 本 App → 允许后台运行"
            OTHER -> "在系统设置里允许本 App 自启动、后台运行，电池设置选「不受限制」"
        }

    /** 各品牌自启动 / 后台管理页面（按顺序尝试，打不开就退回 App 详情页） */
    private val autoStartPages: List<ComponentName>
        get() = when (this) {
            XIAOMI -> listOf(
                ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            )
            HUAWEI -> listOf(
                ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity"),
            )
            HONOR -> listOf(
                ComponentName("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
                ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            )
            OPPO, ONEPLUS, REALME -> listOf(
                ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
                ComponentName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity"),
                ComponentName("com.oplus.safecenter", "com.oplus.safecenter.permission.startup.StartupAppListActivity"),
                ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
            )
            VIVO -> listOf(
                ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
                ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager"),
                ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
            )
            MEIZU -> listOf(
                ComponentName("com.meizu.safe", "com.meizu.safe.permission.SmartBGActivity"),
            )
            SAMSUNG -> listOf(
                ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity"),
            )
            OTHER -> emptyList()
        }

    /** 打开自启动 / 后台设置页 */
    fun openAutoStart(ctx: Context) {
        for (c in autoStartPages) {
            val i = Intent().setComponent(c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra("packageName", ctx.packageName)
                .putExtra("package_name", ctx.packageName)
            if (runCatching { ctx.startActivity(i) }.isSuccess) return
        }
        openAppDetails(ctx)
    }
}
