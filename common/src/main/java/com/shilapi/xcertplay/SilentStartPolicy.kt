package com.shilapi.xcertplay

/** One startup, independent of how long the car takes to join its saved Wi-Fi. */
internal class SilentStartPolicy {
    enum class Action { WAIT, CONNECT, PRESENT, RETRY, STOP }
    enum class Stage { CONNECTING, CONFIG_SENT, WAITING_FOR_PHONE, HANDSHAKE, VIDEO }
    private var stage = Stage.CONNECTING
    private var fastRetryUntil = 0L
    private var deadline = 0L
    private var presenting = false
    private var earlyFailures = 0
    private var lateFailures = 0
    private var pictureRequests = 0
    private var missingPhone: String? = null
    private var retryPhone: String? = null
    private var pictureTimedOut = false
    private var slowVideoPhone: String? = null

    // Only the two explicitly selected phones participate in unattended startup.
    fun phone(primary: String, backup: String?, bonded: Set<String>): String {
        if (backup == null || backup == primary || backup !in bonded) return primary
        return if (missingPhone == primary || retryPhone == backup || primary !in bonded) backup else primary
    }

    fun ended(address: String, online: Boolean) {
        // Once Wi-Fi details have been exchanged, the same phone may still be joining.
        missingPhone = if (online && stage == Stage.CONNECTING) address else null
        retryPhone = if (missingPhone == null) address else null
        if (online && pictureTimedOut) slowVideoPhone = address
    }

    fun lighterVideo(address: String, adaptive: Boolean) = adaptive && address == slowVideoPhone

    fun frameRate(address: String, preferred: Int, adaptive: Boolean) =
        if (lighterVideo(address, adaptive)) minOf(30, preferred) else preferred


    fun progress(): String = when {
        presenting -> "画面已就绪，正在打开 CarPlay"
        stage == Stage.VIDEO -> "会话已建立，等待首帧画面"
        stage == Stage.HANDSHAKE -> "正在与 iPhone 建立会话"
        stage == Stage.CONFIG_SENT || stage == Stage.WAITING_FOR_PHONE -> "已发送网络配置，等待 iPhone 加入"
        else -> "正在连接已配对的 iPhone"
    }

    fun requestPicture(now: Long, stream: Boolean): Boolean {
        if (!stream || stage != Stage.VIDEO || presenting || now >= deadline) return false
        val elapsed = now - (deadline - VIDEO_MS)
        if (pictureRequests >= 2 || elapsed < if (pictureRequests == 0) 2_000L else 8_000L) return false
        pictureRequests++
        return true
    }


    // Only the first event of each newer stage earns time. Repeated control
    // requests and extra TCP connections cannot keep a stalled attempt alive.
    fun advance(now: Long, next: Stage) {
        if (presenting || now >= deadline || next <= stage) return
        stage = next
        deadline = now + when (next) {
            Stage.CONNECTING -> 75_000L
            Stage.CONFIG_SENT, Stage.WAITING_FOR_PHONE -> PHONE_JOIN_MS
            Stage.HANDSHAKE -> 30_000L
            Stage.VIDEO -> VIDEO_MS
        }
    }

    fun next(now: Long, allowed: Boolean, ready: Boolean, connecting: Boolean,
             live: Boolean, rendered: Boolean, failed: Boolean): Action {
        if (!allowed) return Action.STOP
        if (!connecting) {
            if (!ready) return Action.WAIT
            if (fastRetryUntil == 0L) fastRetryUntil = now + 120_000L
            stage = Stage.CONNECTING
            deadline = now + 75_000L
            presenting = false
            pictureRequests = 0
            pictureTimedOut = false
            return Action.CONNECT
        }
        if (failed || !ready || (presenting && !live)) return Action.RETRY
        if (now >= deadline) {
            pictureTimedOut = stage == Stage.VIDEO && !presenting && live && !rendered
            return Action.RETRY
        }
        if (presenting || !live || !rendered) return Action.WAIT
        presenting = true
        deadline = now + 12_000L
        return Action.PRESENT
    }

    fun retryDelay(now: Long): Long {
        if (now < fastRetryUntil) {
            val delay = minOf(10_000L, 3_000L shl earlyFailures)
            earlyFailures = minOf(2, earlyFailures + 1)
            return delay
        }
        val delay = 15_000L shl lateFailures
        lateFailures = minOf(2, lateFailures + 1)
        return delay
    }

    companion object {
        private const val VIDEO_MS = 20_000L
        const val PHONE_JOIN_MS = 60_000L
        fun matchesPhone(selected: String?, address: String?) =
            !selected.isNullOrBlank() && selected.equals(address, ignoreCase = true)

        // Android 9 can mask the SSID without location access. ExistingWifiManager
        // still checks the network during attachment. A known mismatch must wait.
        fun wifiReady(saved: String, actual: String?, associated: Boolean, hasAddress: Boolean) =
            saved.isNotBlank() && associated && hasAddress && (actual == null || saved == actual)
    }
}
