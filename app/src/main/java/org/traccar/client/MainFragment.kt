/*
 * Copyright 2012 - 2023 Anton Tananaev (anton@traccar.org)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.traccar.client

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.SharedPreferences.*
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.preference.PreferenceManager
import java.util.*
import androidx.core.graphics.toColorInt
import android.provider.Settings
import android.content.BroadcastReceiver
import android.content.IntentFilter

class MainFragment : Fragment(R.layout.fargment_main), OnSharedPreferenceChangeListener {

    private lateinit var sharedPreferences: SharedPreferences
    private lateinit var alarmManager: AlarmManager
    private lateinit var alarmIntent: PendingIntent
    private var requestingPermissions: Boolean = false

    private lateinit var etDriverId: EditText
    private lateinit var btnSave: Button
    private lateinit var switchLockId: SwitchCompat
    private lateinit var tvState: TextView
    private lateinit var tvStatusDesc: TextView
    private lateinit var ivServerStatusIcon: ImageView
    private lateinit var btnAcceptAndDone: Button
    private var pausedByLocationOff = false

    // --- هنا تعديل: المستمع اللحظي لقفل أو فتح خدمة الموقع (GPS) على مستوى النظام ---
    private val locationProviderReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == LocationManager.PROVIDERS_CHANGED_ACTION) {
                val ctx = context ?: return
                val enabled = isLocationServiceEnabled(ctx)
//                if (!isLocationServiceEnabled(ctx)) {
//                    handleLocationDisabled() // --- هنا تعديل: تحويل الكارد لفقد الاتصال فور قفل اللوكيشن ---
//                } else if (waitingForLocationSettings && sharedPreferences.getBoolean(KEY_STATUS, false)) {
//                    waitingForLocationSettings = false
//                    startTrackingService(checkPermission = true, initialPermission = false)
//                }
                ServerConnectionStateHolder.onLocationChanged(enabled)

                if (!enabled) {
                    handleLocationDisabled()
                } else {
                    resumeIfPausedByLocation()
                }
            }
        }
    }


    // جديد: Listener مباشر على ServerConnectionStateHolder بدلاً من الاعتماد على رسائل StatusActivity
    private val connectionStateListener: (ServerConnectionState) -> Unit = { state ->
        activity?.runOnUiThread {
            if (!isLocationServiceEnabled(requireContext()) && sharedPreferences.getBoolean(KEY_STATUS, false)) {
                handleLocationDisabled()
                return@runOnUiThread
            }

            when (state) {
                is ServerConnectionState.Connected -> {
                    tvState.text = "متصل"
                    tvState.setTextColor("#4CAF50".toColorInt())
                    tvStatusDesc.text = ""
                    tvStatusDesc.visibility = View.GONE
                    ivServerStatusIcon.setImageResource(R.drawable.ic_online)
                }

                is ServerConnectionState.Connecting -> {
                    tvState.text = "جاري الاتصال..."
                    tvState.setTextColor("#F57C00".toColorInt())
                    tvStatusDesc.text = ""
                    tvStatusDesc.visibility = View.GONE
                    ivServerStatusIcon.setImageResource(R.drawable.ic_renew)
                }

                is ServerConnectionState.Disconnected -> {
                    tvState.text = "غير متصل"
                    tvState.setTextColor(Color.RED)
                    tvStatusDesc.text = "تحقق من اتصال الإنترنت أو الموقع"
                    ivServerStatusIcon.visibility = View.VISIBLE
                    ivServerStatusIcon.setImageResource(R.drawable.ic_disconnect)
                }

                is ServerConnectionState.LocationDisabled -> {
                    tvState.text = "لا يوجد اتصال"
                    tvState.setTextColor(Color.RED)
                    tvStatusDesc.text = "اللوكيشن (GPS) مقفول، برجاء تفعيله للمتابعة"
                    tvStatusDesc.visibility = View.VISIBLE
                    ivServerStatusIcon.setImageResource(R.drawable.ic_location_off)
                }
            }
        }
    }


    @SuppressLint("UnspecifiedImmutableFlag")
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        sharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())

        etDriverId = view.findViewById(R.id.et_driver_id)
        btnSave = view.findViewById(R.id.btn_save)
        switchLockId = view.findViewById(R.id.sw_lock_id)
        tvState = view.findViewById(R.id.tv_state)
        tvStatusDesc = view.findViewById(R.id.tv_status_desc)
        ivServerStatusIcon = view.findViewById(R.id.iv_server_status_icon)
        btnAcceptAndDone = view.findViewById(R.id.btn_accept_and_done)


        alarmManager = requireActivity().getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val originalIntent = Intent(activity, AutostartReceiver::class.java)
        originalIntent.addFlags(Intent.FLAG_RECEIVER_FOREGROUND)

        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        alarmIntent = PendingIntent.getBroadcast(activity, 0, originalIntent, flags)

        setupListeners()

        setupInitialState()
    }

    private fun setupInitialState() {
        val savedDeviceId = sharedPreferences.getString(KEY_DEVICE, "") ?: ""
        val isTrackingActive = sharedPreferences.getBoolean(KEY_STATUS, false)
        val gpsEnabled = isLocationServiceEnabled(requireContext())
        ServerConnectionStateHolder.onLocationChanged(gpsEnabled) // --- هنا كود جديد ---

        ServerConnectionStateHolder.setTrackingActive(isTrackingActive && savedDeviceId.isNotEmpty())

        // 1. استرجاع الـ ID المحفوظ وعرضه في الشاشة
        if (savedDeviceId.isNotEmpty()) {
            etDriverId.setText(savedDeviceId)
        }

        if (savedDeviceId.isNotEmpty()) {
            etDriverId.setText(savedDeviceId)
        }

        if (savedDeviceId.isEmpty() || !isTrackingActive) {
            stopTrackingService()
            if (!pausedByLocationOff) {
                ServerConnectionStateHolder.onServiceStopped()
            }
        } else if (!gpsEnabled) {
            handleLocationDisabled()
        }
    }

    private fun setupListeners() {

        val isInitiallyLocked = sharedPreferences.getBoolean(KEY_LOCK_STATE, false)
        switchLockId.isChecked = isInitiallyLocked

        // تهيئة الواجهة بناءً على حالة السويتش
        etDriverId.isEnabled = !isInitiallyLocked
        btnSave.isEnabled = !isInitiallyLocked
        etDriverId.alpha = if (isInitiallyLocked) 0.25f else 1.0f
        btnSave.alpha = if (isInitiallyLocked) 0.25f else 1.0f

        // 2. دمج اللوجك في Listener واحد فقط للسويتش
        switchLockId.setOnCheckedChangeListener { _, isChecked ->

            sharedPreferences.edit().putBoolean(KEY_LOCK_STATE, isChecked).apply()

            val isEnabled = !isChecked
            etDriverId.isEnabled = isEnabled
            btnSave.isEnabled = isEnabled
            etDriverId.alpha = if (isChecked) 0.25f else 1.0f
            btnSave.alpha = if (isChecked) 0.25f else 1.0f
        }

        btnSave.setOnClickListener {
            val inputDeviceId = etDriverId.text.toString().trim()

            if (inputDeviceId.isNotEmpty()) {
                sharedPreferences.edit().putString(KEY_DEVICE, inputDeviceId).apply()
                pausedByLocationOff = false // --- هنا كود جديد ---

                val gpsEnabled = isLocationServiceEnabled(requireContext())
                ServerConnectionStateHolder.onLocationChanged(gpsEnabled)


                sharedPreferences.edit().putBoolean(KEY_STATUS, true).apply()
                ServerConnectionStateHolder.onSaveClicked()
                startTrackingService(checkPermission = true, initialPermission = false)

            } else {
                Toast.makeText(requireContext(), "برجاء إدخال معرّف الجهاز أولاً", Toast.LENGTH_SHORT).show()
            }

        }
    }


    override fun onStart() {
        super.onStart()
        if (requestingPermissions) {
            requestingPermissions = BatteryOptimizationHelper().requestException(requireContext())
        }
    }

    override fun onResume() {
        super.onResume()
        sharedPreferences.registerOnSharedPreferenceChangeListener(this)
        ServerConnectionStateHolder.addListener(connectionStateListener)

        // --- هنا تعديل: تسجيل مستمع تغير حالة الـ GPS/Location ---
        val filter = IntentFilter(LocationManager.PROVIDERS_CHANGED_ACTION)
        ContextCompat.registerReceiver(
            requireContext(),
            locationProviderReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED
        )

        val gpsEnabled = isLocationServiceEnabled(requireContext())
        ServerConnectionStateHolder.onLocationChanged(gpsEnabled)

        // --- هنا تعديل: التحقق عند فتح الشاشة أو الرجوع من إعدادات اللوكيشن ---
        val isTrackingActive = sharedPreferences.getBoolean(KEY_STATUS, false)
        if (!gpsEnabled) {
            if (isTrackingActive) {
                handleLocationDisabled()
            }
        } else {
            resumeIfPausedByLocation()
        }

    }

    override fun onPause() {
        super.onPause()
        sharedPreferences.unregisterOnSharedPreferenceChangeListener(this)
        ServerConnectionStateHolder.removeListener(connectionStateListener)

        try {
            requireContext().unregisterReceiver(locationProviderReceiver)
        } catch (_: IllegalArgumentException) {
            // لم يكن مسجلاً أو تم فك تسجيله مسبقاً
        }

    }

    private fun setPreferencesEnabled(enabled: Boolean) {
        etDriverId.isEnabled = enabled
    }

    override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, key: String?) {
        when (key) {
            KEY_DEVICE -> {
                // لو الـ ID اتغير في الشيرد من مكان تاني، حدّث الـ EditText
                val currentId = sharedPreferences?.getString(KEY_DEVICE, "") ?: ""
                if (etDriverId.text.toString() != currentId) {
                    etDriverId.setText(currentId)
                }
            }

            KEY_STATUS -> {
                // لو حالة التتبع اتغيرت لـ false (مثلاً الخدمة وقفت من السيرفر أو النظام)
                val isTrackingActive = sharedPreferences?.getBoolean(KEY_STATUS, false) ?: false
                if (!isTrackingActive) {
                    ServerConnectionStateHolder.onServiceStopped()
                }
            }
        }

    }

    private fun showBackgroundLocationDialog(context: Context, onSuccess: () -> Unit) {
        val builder = AlertDialog.Builder(context)
        val option = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.packageManager.backgroundPermissionOptionLabel
        } else {
                context.getString(R.string.request_background_option)
        }
        builder.setMessage(context.getString(R.string.request_background, option))
        builder.setPositiveButton(android.R.string.ok) { _, _ -> onSuccess() }
        builder.setNegativeButton(android.R.string.cancel, null)
        builder.show()
    }

    // Start Service - Start the logic
//    private fun startTrackingService(checkPermission: Boolean, initialPermission: Boolean) {
//        // --- هنا تعديل: منع بدء الخدمة لو اللوكيشن نفسه مقفول على الجهاز ---
//        if (!isLocationServiceEnabled(requireContext())) {
//            handleLocationDisabled()
//            return
//        }
//
//        var permission = initialPermission
//        if (checkPermission) {
//            val requiredPermissions: MutableSet<String> = HashSet()
//            if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
//                requiredPermissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
//            }
//            permission = requiredPermissions.isEmpty()
//            if (!permission) {
//                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
//                    requestPermissions(requiredPermissions.toTypedArray(), PERMISSIONS_REQUEST_LOCATION)
//                }
//                return
//            }
//        }
//        if (permission) {
//            setPreferencesEnabled(false)
//            ContextCompat.startForegroundService(requireContext(), Intent(activity, TrackingService::class.java))
//            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
//                alarmManager.setInexactRepeating(
//                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
//                    ALARM_MANAGER_INTERVAL.toLong(), ALARM_MANAGER_INTERVAL.toLong(), alarmIntent
//                )
//            }
//
//            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
//                && ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
//                requestingPermissions = true
//                showBackgroundLocationDialog(requireContext()) {
//                    requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), PERMISSIONS_REQUEST_BACKGROUND_LOCATION)
//                }
//            } else {
//                requestingPermissions = BatteryOptimizationHelper().requestException(requireContext())
//            }
//        } else {
//            sharedPreferences.edit().putBoolean(KEY_STATUS, false).apply()
//            ServerConnectionStateHolder.onServiceStopped()
//        }
//    }

    // Start Service - Start the logic
    private fun startTrackingService(checkPermission: Boolean, initialPermission: Boolean) {
        var permission = initialPermission
        if (checkPermission) {
            val requiredPermissions: MutableSet<String> = HashSet()
            if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                requiredPermissions.add(Manifest.permission.ACCESS_FINE_LOCATION)
            }
            permission = requiredPermissions.isEmpty()
            if (!permission) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                    requestPermissions(requiredPermissions.toTypedArray(), PERMISSIONS_REQUEST_LOCATION) // <-- تعديل: يطلب صلاحية الموقع أولاً قبل فحص تشغيل الـ GPS
                }
                return
            }
        }

        if (!isLocationServiceEnabled(requireContext())) { // <-- تعديل: نتحقق من تشغيل الـ GPS بعد فحص الصلاحية
            handleLocationDisabled()
            return
        }

        if (permission) {
            setPreferencesEnabled(false)
            ContextCompat.startForegroundService(requireContext(), Intent(activity, TrackingService::class.java))
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
                alarmManager.setInexactRepeating(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    ALARM_MANAGER_INTERVAL.toLong(), ALARM_MANAGER_INTERVAL.toLong(), alarmIntent
                )
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                && ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.ACCESS_BACKGROUND_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                requestingPermissions = true
                showBackgroundLocationDialog(requireContext()) {
                    requestPermissions(arrayOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), PERMISSIONS_REQUEST_BACKGROUND_LOCATION)
                }
            } else {
                requestingPermissions = BatteryOptimizationHelper().requestException(requireContext())
            }
        } else {
            sharedPreferences.edit().putBoolean(KEY_STATUS, false).apply()
            ServerConnectionStateHolder.onServiceStopped()
        }
    }

    private fun stopTrackingService() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            alarmManager.cancel(alarmIntent)
        }
        requireActivity().stopService(Intent(activity, TrackingService::class.java))
        setPreferencesEnabled(true)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        if (requestCode == PERMISSIONS_REQUEST_LOCATION) {
            var granted = true
            for (result in grantResults) {
                if (result != PackageManager.PERMISSION_GRANTED) {
                    granted = false
                    break
                }
            }
            startTrackingService(false, granted)
        }
    }

    // يفحص هل خدمة الموقع (GPS / Location) مفعلة فعلياً على الجهاز وليس فقط صلاحية التطبيق
    private fun isLocationServiceEnabled(context: Context): Boolean {
        val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            locationManager.isLocationEnabled
        } else {
            locationManager.isProviderEnabled(LocationManager.GPS_PROVIDER) ||
                    locationManager.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
        }
    }

    // يحول الكارد فوراً إلى حالة فقد الاتصال عند قفل اللوكيشن ويوقف الخدمة الحالية
    private fun handleLocationDisabled() {
        val wasActive = sharedPreferences.getBoolean(KEY_STATUS, false)
        if (wasActive) {
            pausedByLocationOff = true
        }
        sharedPreferences.edit().putBoolean(KEY_STATUS, false).apply()
        stopTrackingService()
        ServerConnectionStateHolder.onLocationChanged(false)

    }

    // --- هنا كود جديد: يعيد تشغيل التتبع تلقائياً عند فتح الـ GPS بعد إيقافه بسبب اللوكيشن ---
    private fun resumeIfPausedByLocation() {
        if (!isAdded || !pausedByLocationOff) return
      //  val shouldResume = pausedByLocationOff || (!pausedByLocationOff && sharedPreferences.getBoolean(KEY_STATUS, false))
       // if (!shouldResume) return

        val savedDeviceId = sharedPreferences.getString(KEY_DEVICE, "")?.trim().orEmpty()
        if (savedDeviceId.isEmpty()) {
            pausedByLocationOff = false
            return
        }

        pausedByLocationOff = false
        sharedPreferences.edit().putBoolean(KEY_STATUS, true).apply()
        ServerConnectionStateHolder.onLocationChanged(true)
        ServerConnectionStateHolder.onSaveClicked()
        startTrackingService(checkPermission = true, initialPermission = false)

    }



    companion object {
        private val TAG = MainFragment::class.java.simpleName
        private const val ALARM_MANAGER_INTERVAL = 15000
        const val KEY_DEVICE = "id"
        const val KEY_URL = "url"
        const val KEY_ACCURACY = "accuracy"
        const val KEY_STATUS = "status"
//        const val KEY_BUFFER = "buffer"
        const val KEY_WAKELOCK = "wakelock"

        const val  KEY_LOCK_STATE = "lock_state"
        private const val PERMISSIONS_REQUEST_LOCATION = 2
        private const val PERMISSIONS_REQUEST_BACKGROUND_LOCATION = 3
    }

}
