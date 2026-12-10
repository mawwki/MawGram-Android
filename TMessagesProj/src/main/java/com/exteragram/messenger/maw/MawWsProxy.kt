package com.exteragram.messenger.maw

import com.exteragram.messenger.proxy.ProxyController
import org.telegram.messenger.FileLog
import org.telegram.messenger.MessagesController
import org.telegram.messenger.NotificationCenter
import org.telegram.messenger.SharedConfig
import org.telegram.tgnet.ConnectionsManager
import org.telegram.utils.proxy.ProxySettings
import java.net.ServerSocket
import java.security.SecureRandom

/**
 * 1:1 port of Telegram/SourceFiles/extera/extera_ws_proxy.h & extera_ws_proxy.cpp
 * adapted for Android loopback MTProto / WS proxy configuration.
 */
object MawWsProxy {

    private const val DEFAULT_PORT = 1443
    private const val PORT_ATTEMPTS = 20

    @JvmStatic
    fun enabled(): Boolean = MawConfig.boolValue("ws_proxy")

    @JvmStatic
    fun secret(): String {
        var s = MawConfig.stringValue("ws_proxy_secret").trim()
        if (s.length != 32) {
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            s = bytes.joinToString("") { "%02x".format(it) }
            MawConfig.setString("ws_proxy_secret", s)
        }
        return s
    }

    @JvmStatic
    fun choosePort(): Int {
        val saved = MawConfig.intValue("ws_proxy_port")
        val start = if (saved in 1024..65000) saved else DEFAULT_PORT
        for (i in 0 until PORT_ATTEMPTS) {
            val candidate = start + i
            try {
                ServerSocket(candidate).use {
                    MawConfig.setInt("ws_proxy_port", candidate)
                    return candidate
                }
            } catch (_: Throwable) {
            }
        }
        return start
    }

    @JvmStatic
    fun buildMtprotoSecret(): String {
        val sec = secret()
        val fakeTls = MawConfig.stringValue("ws_proxy_fake_tls").trim()
        return if (fakeTls.isEmpty()) {
            "dd$sec"
        } else {
            val hexDomain = fakeTls.toByteArray(Charsets.UTF_8).joinToString("") { "%02x".format(it) }
            "ee$sec$hexDomain"
        }
    }

    /** Whether something really accepts connections on the loopback port: the proxy server has to be running. */
    private fun hasLocalListener(port: Int): Boolean {
        return try {
            java.net.Socket().use { socket ->
                socket.connect(java.net.InetSocketAddress("127.0.0.1", port), 250)
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * @return whether the proxy was applied. Nothing listens on the loopback port unless a proxy server runs there,
     * and pointing Telegram at a dead port cuts the connection entirely — so the proxy is not applied in that case.
     */
    @JvmStatic
    fun setEnabled(on: Boolean): Boolean {
        if (on) {
            val port = choosePort()
            if (!hasLocalListener(port)) {
                // no proxy server on 127.0.0.1:port — leave Telegram on a direct connection
                MawConfig.setBool("ws_proxy", false)
                FileLog.e("MawWsProxy: nothing listens on 127.0.0.1:" + port + ", proxy not applied")
                return false
            }
            MawConfig.setBool("ws_proxy", true)
            applyProxyToTelegram(port)
            return true
        }
        MawConfig.setBool("ws_proxy", false)
        disableProxyInTelegram()
        return true
    }

    @JvmStatic
    fun applyProxyToTelegram() {
        applyProxyToTelegram(choosePort())
    }

    @JvmStatic
    fun applyProxyToTelegram(port: Int) {
        try {
            val secretStr = buildMtprotoSecret()
            val settings = ProxySettings.builder()
                .setType(ProxySettings.Type.MTPROTO)
                .setAddress("127.0.0.1")
                .setPort(port)
                .setSecret(secretStr)
                .build()
            val info = SharedConfig.ProxyInfo(settings)
            val controller = ProxyController.getInstance()
            val saved = controller.saveProxy(info, null, "MawGram WS Proxy")
            controller.setCurrentProxy(saved)
            val prefs = MessagesController.getGlobalMainSettings()
            val editor = prefs.edit()
            editor.putBoolean("proxy_enabled", true)
            saved.settings.toSharedPreferences(editor)
            editor.apply()
            ConnectionsManager.setProxySettings(true, saved.settings)
            NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
        } catch (e: Throwable) {
            FileLog.e("MawWsProxy applyProxy error", e)
        }
    }

    @JvmStatic
    fun disableProxyInTelegram() {
        try {
            val cur = ProxyController.getInstance().getCurrentProxy() ?: SharedConfig.currentProxy
            if (cur != null && cur.settings.address == "127.0.0.1") {
                val prefs = MessagesController.getGlobalMainSettings()
                prefs.edit().putBoolean("proxy_enabled", false).apply()
                ConnectionsManager.setProxySettings(false, ProxySettings.EMPTY)
                NotificationCenter.getGlobalInstance().postNotificationName(NotificationCenter.proxySettingsChanged)
            }
        } catch (e: Throwable) {
            FileLog.e("MawWsProxy disableProxy error", e)
        }
    }
}
