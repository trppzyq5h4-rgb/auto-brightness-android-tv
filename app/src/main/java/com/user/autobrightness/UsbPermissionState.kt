package com.user.autobrightness

/**
 * Общее состояние запроса USB-права.
 *
 * Android выдаёт доступ к USB-устройству только на одну сессию подключения, поэтому
 * после каждого включения телевизора разрешение нужно заново. Здесь держим два флага,
 * чтобы приложение не спамило системными окнами:
 *  - inFlight — запрос уже показан, новые не отправляем, пока не придёт ответ;
 *  - deniedAt — пользователь отказался, ждём паузу, прежде чем спрашивать снова.
 */
object UsbPermissionState {

    @Volatile
    var inFlight: Boolean = false

    @Volatile
    var deniedAt: Long = 0L

    fun onRequestSent() {
        inFlight = true
    }

    fun onResult(granted: Boolean) {
        inFlight = false
        if (!granted) deniedAt = System.currentTimeMillis()
    }

    /** Новое подключение камеры — прошлый отказ больше не актуален. */
    fun onAttached() {
        deniedAt = 0L
        inFlight = false
    }

    fun isBackingOff(now: Long, backoffMs: Long): Boolean =
        deniedAt > 0L && now - deniedAt < backoffMs

    /** Ручной вызов из интерфейса: сбрасываем паузу и показываем окно заново. */
    fun allowManualRetry() {
        deniedAt = 0L
        inFlight = false
    }
}
