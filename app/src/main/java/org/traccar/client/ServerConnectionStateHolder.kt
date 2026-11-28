package org.traccar.client

import android.os.Handler
import android.os.Looper

object ServerConnectionStateHolder {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<(ServerConnectionState) -> Unit>()

    private var isServiceRunning = false
    private var isTrackingActive = false
    private var isNetworkAvailable = false
    private var isLocationEnabled = true
    private var isRequestInFlight = false
    private var lastRequestSucceeded: Boolean? = null

    var currentState: ServerConnectionState = ServerConnectionState.Disconnected
        private set

    fun addListener(listener: (ServerConnectionState) -> Unit) {
        listeners.add(listener)
        mainHandler.post { listener(currentState) }
    }

    fun removeListener(listener: (ServerConnectionState) -> Unit) {
        listeners.remove(listener)
    }

    fun setTrackingActive(active: Boolean) {
        isTrackingActive = active
        recomputeState(forceConnecting = active && isLocationEnabled && isNetworkAvailable)
    }


    fun onSaveClicked() {
        isTrackingActive = true // new
        lastRequestSucceeded = null
        recomputeState(forceConnecting = true)
    }

    fun onServiceStarted() {
        isServiceRunning = true
        isTrackingActive = true
        lastRequestSucceeded = null

        recomputeState(forceConnecting = true)
    }

    fun onServiceStopped() {
        isServiceRunning = false
        isTrackingActive = false
        isRequestInFlight = false
        lastRequestSucceeded = null
        recomputeState(forceConnecting = false)
    }


    // يُستدعى عند تغير حالة الشبكة؛ ولو رجعت والخدمة شغالة يظهر "جاري الاتصال" لحين رد الطلب
    fun onNetworkChanged(isOnline: Boolean) {
        val cameBackOnline = !isNetworkAvailable && isOnline
        isNetworkAvailable = isOnline
        if (!isOnline) {
            isRequestInFlight = false
        }
        recomputeState(forceConnecting = cameBackOnline && isServiceRunning && isLocationEnabled)
    }

    // --- هنا كود جديد: يُستدعى عند قفل أو فتح الـ GPS بنفس منطق onNetworkChanged ---
    fun onLocationChanged(isEnabled: Boolean) {
        val cameBackEnabled = !isLocationEnabled && isEnabled
        isLocationEnabled = isEnabled
        if (!isEnabled) {
            isRequestInFlight = false
        }
        recomputeState(forceConnecting = cameBackEnabled && isServiceRunning && isNetworkAvailable)
    }

    // يُستدعى قبل بدء إرسال الطلب فعلياً؛ لا يُرجع الحالة لـ Connecting لو كانت Connected بالفعل
    fun onRequestStarted() {
        if (!isServiceRunning || !isNetworkAvailable|| !isLocationEnabled ) return
        isRequestInFlight = true
        recomputeState(forceConnecting = lastRequestSucceeded != true)
    }

    // يُستدعى عند انتهاء الطلب بنتيجة النجاح (true) أو الفشل (false)
    fun onRequestCompleted(success: Boolean) {
        isRequestInFlight = false
        lastRequestSucceeded = success
        recomputeState(forceConnecting = false)
    }

    // حساب الحالة التالية بناءً على أولوية الشروط وإرسالها للـ listeners عند تغيرها فقط -Main Logic
    private fun recomputeState(forceConnecting: Boolean) {
        val nextState = when {
//            !isServiceRunning || !isNetworkAvailable || !isLocationEnabled -> ServerConnectionState.Disconnected // --- هنا تعديل ---
//            lastRequestSucceeded == false && !isRequestInFlight -> ServerConnectionState.Disconnected
//            forceConnecting || isRequestInFlight || lastRequestSucceeded == null -> ServerConnectionState.Connecting
//            lastRequestSucceeded == true -> ServerConnectionState.Connected
//            else -> ServerConnectionState.Connecting
//            isTrackingActive && !isLocationEnabled -> ServerConnectionState.LocationDisabled
//            !isServiceRunning || !isNetworkAvailable -> ServerConnectionState.Disconnected
//            lastRequestSucceeded == false && !isRequestInFlight -> ServerConnectionState.Disconnected
//            forceConnecting || isRequestInFlight || lastRequestSucceeded == null -> ServerConnectionState.Connecting
//            lastRequestSucceeded == true -> ServerConnectionState.Connected
//            else -> ServerConnectionState.Connecting

            //2--
//
//            isTrackingActive && !isLocationEnabled -> ServerConnectionState.LocationDisabled
//            !isServiceRunning || !isNetworkAvailable -> ServerConnectionState.Disconnected
//            lastRequestSucceeded == false && !isRequestInFlight -> ServerConnectionState.Disconnected
//            forceConnecting || isRequestInFlight || lastRequestSucceeded == null -> ServerConnectionState.Connecting
//            lastRequestSucceeded == true -> ServerConnectionState.Connected
//            else -> ServerConnectionState.Connecting

            isTrackingActive && !isLocationEnabled -> ServerConnectionState.LocationDisabled
            !isServiceRunning || !isNetworkAvailable -> ServerConnectionState.Disconnected
            lastRequestSucceeded == false && !isRequestInFlight -> ServerConnectionState.Disconnected
            lastRequestSucceeded == true && !isRequestInFlight && !forceConnecting -> ServerConnectionState.Connected // <-- تعديل: ترتيب حالة متصل قبل جاري الاتصال عند نجاح آخر طلب وعدم وجود طلب جاري
            forceConnecting || isRequestInFlight || lastRequestSucceeded == null -> ServerConnectionState.Connecting
            else -> ServerConnectionState.Connected // <-- تعديل: افتراضي متصل إذا لم يتحقق شرط جاري الاتصال
        }

        if (nextState != currentState) {
            currentState = nextState
            dispatchState(nextState)
        }
    }

    private fun dispatchState(state: ServerConnectionState) {
        mainHandler.post {
            for (listener in listeners.toList()) {
                listener(state)
            }
        }
    }

}