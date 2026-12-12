package app.pikapika.nativeclient

internal object NativeCore {
    init {
        System.loadLibrary("pikapika_core")
    }

    external fun configureNetwork(proxy: String, apiIp: String, imageIp: String)

    external fun login(account: String, password: String): String

    external fun validateSession(token: String)

    external fun extra(token: String, request: String): String

    external fun browse(token: String, request: String): String

    external fun cover(server: String, path: String): ByteArray
}
