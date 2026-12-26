package app.jasmine.nativeclient

@androidx.annotation.Keep
internal fun interface PageSizeListener {
    fun onSize(width: Int, height: Int)
}

internal object NativeCore {
    init {
        System.loadLibrary("jasmine_core")
    }

    external fun setImageBudget(mebibytes: Int)

    external fun interfaceVersion(): Int

    external fun request(payload: String, size: PageSizeListener? = null): String?
}
