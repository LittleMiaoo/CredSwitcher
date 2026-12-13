package io.github.littlemiaoo.passkeyswitch.core

enum class TimelineStep { DEV_OPTIONS, WIFI, NOTIFICATIONS, PAIR, CONNECT, VERIFY }

/** ATTENTION 表示没满足但不阻塞后续步骤，只用于通知权限。 */
enum class StepStatus { DONE, CURRENT, ATTENTION, PENDING }

data class TimelineEntry(val step: TimelineStep, val status: StepStatus)

data class WirelessInputs(
    val devOptionsEnabled: Boolean,
    val wifiConnected: Boolean,
    val notificationsUsable: Boolean,
    val paired: Boolean,
)

/** 六步始终全部列出；第一个未完成的阻塞步骤为 CURRENT，其后为 PENDING。 */
fun wirelessTimeline(
    inputs: WirelessInputs,
    lastFailure: ChannelOpenResult?,
    connected: Boolean,
    verified: Boolean,
): List<TimelineEntry> {
    // 已连接说明前四步都已满足，输入可能滞后
    val devDone = connected || inputs.devOptionsEnabled
    val wifiDone = connected || inputs.wifiConnected
    val pairDone = connected || (inputs.paired && lastFailure != ChannelOpenResult.NeedsPairing)
    val blocking = listOf(
        TimelineStep.DEV_OPTIONS to devDone,
        TimelineStep.WIFI to wifiDone,
        TimelineStep.PAIR to pairDone,
        TimelineStep.CONNECT to connected,
        TimelineStep.VERIFY to (connected && verified),
    )
    val firstUnfinished = blocking.indexOfFirst { !it.second }
    val statusOf = blocking.mapIndexed { index, (step, done) ->
        step to when {
            done -> StepStatus.DONE
            index == firstUnfinished -> StepStatus.CURRENT
            else -> StepStatus.PENDING
        }
    }.toMap()
    val notifications = when {
        inputs.notificationsUsable || pairDone -> StepStatus.DONE
        !devDone || !wifiDone -> StepStatus.PENDING
        else -> StepStatus.ATTENTION
    }
    return TimelineStep.entries.map { step ->
        TimelineEntry(step, if (step == TimelineStep.NOTIFICATIONS) notifications else statusOf.getValue(step))
    }
}

fun isXiaomiFamily(manufacturer: String): Boolean =
    manufacturer.lowercase() in setOf("xiaomi", "redmi", "poco")

/** 不能只看品牌：刷了第三方系统的小米手机没有这个开关，查到的总是"没打开"，会永远无法写入。 */
fun hasAdbSecuritySwitch(manufacturer: String, classExists: (String) -> Boolean): Boolean =
    isXiaomiFamily(manufacturer) && classExists("miui.os.Build")
