package `in`.lumevo.erp

fun MainActivity.checkUpdates(manual: Boolean = false) {
    if (manual) external("https://play.google.com/store/apps/details?id=$packageName")
}
