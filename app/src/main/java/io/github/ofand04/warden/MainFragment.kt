package io.github.ofand04.warden

import android.Manifest
import android.app.Activity
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.cardview.widget.CardView
import androidx.constraintlayout.widget.Group
import androidx.core.content.ContextCompat
import androidx.core.view.isGone
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.navigation.fragment.NavHostFragment
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textview.MaterialTextView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.Executor

/*
 * MainFragment class
 */
class MainFragment: Fragment() {

    /* Define log tag */
    private val TAG: String = MainFragment::class.java.simpleName


    /* Main class variables */
    private var isArmed: Boolean = false
    private var deviceIsPluggedIn: Boolean = false
    private var deviceIsSecured: Boolean = false
    private var setupPhase: Int = 0
    private var bound: Boolean = false
    private val isMiuiDevice = Build.MANUFACTURER.equals("Xiaomi", ignoreCase = true)
    private lateinit var guardService: GuardService
    private lateinit var deviceStateIcon: ImageView
    private lateinit var setupCheckViews: CardView
    private lateinit var deviceSecuredCheckViews: LinearLayout
    private lateinit var adminCheckViews: LinearLayout
    private lateinit var cameraCheckViews: LinearLayout
    private lateinit var deviceSecuredCheckButton: MaterialButton
    private lateinit var adminCheckButton: MaterialButton
    private lateinit var cameraCheckButton: MaterialButton
    private lateinit var statusTitle: TextView
    private lateinit var statusSubtitle: TextView
    private lateinit var signatureViews: LinearLayout
    private lateinit var alertTextViews: Group
    private lateinit var alertText: MaterialTextView
    private lateinit var helpAndSettingsViews: Group
    private lateinit var mainButton: MaterialButton
    private lateinit var helpButton: ImageButton
    private lateinit var settingsButton: ImageButton
    private lateinit var executor: Executor
    private lateinit var biometricPrompt: BiometricPrompt
    private lateinit var promptInfo: BiometricPrompt.PromptInfo


    /* Overrides onCreate from Fragment */
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // create prompt for authentication
        createAuthenticationPrompt()
    }


    /* Overrides onCreateView from Fragment */
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        // find views
        val rootView: View = inflater.inflate(R.layout.fragment_main, container, false)
        deviceStateIcon = rootView.findViewById(R.id.device_state_icon)
        setupCheckViews = rootView.findViewById(R.id.setup_check_views)
        deviceSecuredCheckViews = rootView.findViewById(R.id.device_secured_check_views)
        adminCheckViews = rootView.findViewById(R.id.admin_check_views)
        cameraCheckViews = rootView.findViewById(R.id.camera_check_views)
        statusTitle = rootView.findViewById(R.id.status_title)
        statusSubtitle = rootView.findViewById(R.id.status_subtitle)
        signatureViews = rootView.findViewById(R.id.signature_views)
        alertTextViews = rootView.findViewById(R.id.alert_text_views)
        alertText = rootView.findViewById(R.id.alert_text)
        helpAndSettingsViews = rootView.findViewById(R.id.help_and_settings_views)
        mainButton = rootView.findViewById(R.id.button_main)
        helpButton = rootView.findViewById(R.id.button_help)
        settingsButton = rootView.findViewById(R.id.button_settings)
        deviceSecuredCheckButton = rootView.findViewById(R.id.device_secured_check_change_button)
        adminCheckButton = rootView.findViewById(R.id.admin_check_change_button)
        cameraCheckButton = rootView.findViewById(R.id.camera_check_change_button)

        // get navigation controller
        val navHostFragment = activity?.supportFragmentManager?.findFragmentById(R.id.main_host_container) as NavHostFragment
        val navController = navHostFragment.navController

        // set up main button
        mainButton.setOnClickListener {
            handleMainButtonClick()
        }

        // set up help and settings buttons
        helpButton.setOnClickListener {
            navController.navigate(R.id.action_fragment_main_destination_to_fragment_help_destination)
        }
        settingsButton.setOnClickListener {
            navController.navigate(R.id.action_fragment_main_destination_to_fragment_settings_destination)
        }

        // set up device secured and alarm volume check buttons
        deviceSecuredCheckButton.setOnClickListener {
            openSecuritySettings()
        }
        adminCheckButton.setOnClickListener {
            requestDeviceAdmin()
        }
        cameraCheckButton.setOnClickListener {
            requestCameraPermission()
        }
        signatureViews.setOnClickListener {
            openAuthorPage()
        }

        return rootView
    }


    /* Overrides onStart from Fragment */
    override fun onStart() {
        super.onStart()
        // bind to GuardService
        activity?.bindService(Intent(activity, GuardService::class.java), connection, Context.BIND_AUTO_CREATE)
    }


    /* Overrides onResume from Fragment */
    override fun onResume() {
        super.onResume()
        (activity as AppCompatActivity).supportActionBar?.hide()
        // first launch: camera access first, then device admin, one prompt at a time
        runFirstLaunchSetup()
        if (bound) updateStatusViews()
    }


    /* Overrides onStop from Fragment */
    override fun onStop() {
        super.onStop()
        // unbind from GuardService and unregister deviceStateChangedReceiver
        if (bound) {
            LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(deviceStateChangedReceiver)
            activity?.unbindService(connection)
            bound = false
        }
    }


    /* Updates the status views */
    fun updateStatusViews() {
        if (bound) {
            // get device state
            deviceIsSecured = guardService.deviceIsSecured
            deviceIsPluggedIn = guardService.deviceIsPluggedIn
            isArmed = guardService.isArmed
            val alarmActive = guardService.alertIsActive
            val adminActive = AdminReceiver.isActive(requireContext())
            val cameraGranted = ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

            // update the alert text
            alertText.text = getString(R.string.main_alert_text_disarm)

            // setup plugged in state icon
            if (deviceIsPluggedIn) {
                deviceStateIcon.setImageResource(R.drawable.ic_device_state_plugged_in_96dp)
                deviceStateIcon.contentDescription = getString(R.string.descr_icon_device_state_plugged_in)
            } else {
                deviceStateIcon.setImageResource(R.drawable.ic_device_state_unplugged_96dp)
                deviceStateIcon.contentDescription = getString(R.string.descr_icon_device_state_unplugged)
            }

            // set button state
            if (!isArmed && (!deviceIsPluggedIn || !deviceIsSecured)) {
                mainButton.isEnabled = false
            } else {
                mainButton.isEnabled = true
            }
            mainButton.alpha = if (mainButton.isEnabled) 1f else 0.4f

            // set setup check state card: screen lock is required, admin and camera are strongly advised
            val allChecksPassed = deviceIsSecured && adminActive && cameraGranted
            if (allChecksPassed || isArmed) {
                setupCheckViews.isVisible = false
            } else {
                setupCheckViews.isVisible = true
                deviceSecuredCheckViews.isGone = deviceIsSecured
                adminCheckViews.isGone = adminActive
                cameraCheckViews.isGone = cameraGranted
            }

            // set alert state
            // the alarm stays on after a re-plug, so follow the real alarm state, not the charger
            alertTextViews.isVisible = alarmActive

            // set button text
            if (!isArmed) {
                mainButton.text = getString(R.string.button_stay_put)
                helpAndSettingsViews.isVisible = true
            } else {
                mainButton.text = getString(R.string.button_disarm)
                // hide settings once started listening for charging state changes
                helpAndSettingsViews.isVisible = false
            }

            // status headline and button colour: purple = off, green = protected, red = alarm
            val alarmShown = alarmActive
            statusTitle.isVisible = !alarmShown
            statusSubtitle.isVisible = !alarmShown
            if (isArmed) {
                statusTitle.text = getString(R.string.status_protected)
                statusSubtitle.text = getString(R.string.status_protected_hint)
            } else {
                statusTitle.text = getString(R.string.status_not_protected)
                statusSubtitle.text = getString(R.string.status_not_protected_hint)
            }
            val buttonColor = when {
                alarmShown -> R.color.brand_red
                isArmed -> R.color.brand_green
                else -> R.color.brand_purple
            }
            mainButton.backgroundTintList = ContextCompat.getColorStateList(requireContext(), buttonColor)
        }
    }


    /* Handles tap on main button */
    private fun handleMainButtonClick() {
        if (isArmed) {
            if (isMiuiDevice) {
                // MIUI devices need the lock screen to be dismissed first
                dismissKeyguardThenAuthenticate()
            } else {
                biometricPrompt.authenticate(promptInfo)
            }
        } else {
            checkNotificationPermission()
        }
    }


    /* Toggle the main button state */
    private fun toggleMainButtonState() {
        // toggle isArmed and update user interface
        isArmed = !isArmed
        guardService.isArmed = isArmed
        updateStatusViews()
        // start / stop observing device state
        when (isArmed) {
            // CASE: user tapped "Stay Put"
            true -> {
                activity?.startForegroundService(Intent(activity, GuardService::class.java))
                guardService.startObserving()
            }
            // CASE: user tapped "Disarm"
            false -> {
                guardService.stopObserving() // alarm will be stopped if necessary
            }
        }
    }


    /* Creates the prompt for authentication */
    private fun createAuthenticationPrompt() {
        // create the biometric prompt
        executor = ContextCompat.getMainExecutor(requireContext())
        biometricPrompt = BiometricPrompt(requireActivity(), executor, authenticationCallback)

        // create the prompt info
        val promptInfoBuilder = BiometricPrompt.PromptInfo.Builder().apply {
            setTitle(getString(R.string.unlock_prompt_title))
            setSubtitle(getString(R.string.unlock_prompt_text))
        }
        if (Build.VERSION.SDK_INT > Build.VERSION_CODES.Q) {
            // Android 11+ (API 30+)
            promptInfoBuilder.setAllowedAuthenticators(DEVICE_CREDENTIAL)
        } else {
            // Android 10 and below
            promptInfoBuilder.setDeviceCredentialAllowed(true)
        }
        promptInfo = promptInfoBuilder.build()
    }


    /* Dismisses the lock screen and starts authentication - only used on phones using MIUI */
    private fun dismissKeyguardThenAuthenticate() {
        val keyguardManager = requireContext().getSystemService(Context.KEYGUARD_SERVICE) as KeyguardManager
        if (keyguardManager.isKeyguardSecure && keyguardManager.isKeyguardLocked) {
            keyguardManager.requestDismissKeyguard(
                requireActivity(),
                object : KeyguardManager.KeyguardDismissCallback() {
                    override fun onDismissSucceeded() {
                        // lockscreen has been dismissed, start authentication to disable the alarm
                        viewLifecycleOwner.lifecycleScope.launch(Dispatchers.Main) {
                            biometricPrompt.authenticate(promptInfo)
                        }
                    }
                    override fun onDismissError() {
                        Log.e(TAG, "Dismissing the lock screen failed")
                    }
                    override fun onDismissCancelled() {
                        Log.d(TAG, "Dismissing the lock screen cancelled")
                    }
                })
        } else {
            // no secure lock screen present, proceed directly to authentication
            biometricPrompt.authenticate(promptInfo)
        }
    }


    /* Opens the device security settings */
    private fun openSecuritySettings() {
        try {
            startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
        } catch (e: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS))
            } catch (e: Exception) {
                Toast.makeText(requireContext(), getString(R.string.toast_message_unable_to_open_settings), Toast.LENGTH_SHORT).show()
            }
        }
    }


    /* Runs the first-launch permission chain: camera, then device admin */
    private fun runFirstLaunchSetup() {
        when (setupPhase) {
            0 -> {
                setupPhase = 1
                if (!hasCameraPermission()) {
                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                } else {
                    runFirstLaunchSetup()
                }
            }
            1 -> {
                setupPhase = 2
                if (!AdminReceiver.isActive(requireContext())) {
                    requestDeviceAdmin()
                }
            }
        }
    }


    private fun hasCameraPermission(): Boolean =
        ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED


    /* Asks for camera access, or opens the app settings if Android will not ask again */
    private fun requestCameraPermission() {
        if (shouldShowRequestPermissionRationale(Manifest.permission.CAMERA) || setupPhase < 1) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        } else {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${requireContext().packageName}")))
        }
    }


    /* Opens the system screen that activates the device admin */
    private fun requestDeviceAdmin() {
        try {
            deviceAdminLauncher.launch(AdminReceiver.requestIntent(requireContext()))
        } catch (e: Exception) {
            Toast.makeText(requireContext(), getString(R.string.toast_message_unable_to_open_settings), Toast.LENGTH_SHORT).show()
        }
    }


    /* Opens the author's page */
    private fun openAuthorPage() {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Keys.URL_AUTHOR)))
        } catch (e: Exception) {
            Toast.makeText(requireContext(), getString(R.string.toast_message_unable_to_open_settings), Toast.LENGTH_SHORT).show()
        }
    }


    /* Checks the notification permission and toggles the button if permission is granted */
    private fun checkNotificationPermission() {
        if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            // notification permission is granted
            toggleMainButtonState()
        } else if (shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)) {
            // explain why notification permission is required
            showNotificationPermissionRationale()
        } else {
            // request permission
            requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }


    /* Shows the notification with an explanation why the permission is needed */
    private fun showNotificationPermissionRationale() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.dialog_notification_permission_rationale_title)
            .setMessage(R.string.dialog_notification_permission_rationale_text)
            .setPositiveButton(R.string.dialog_button_ok) { _, _ ->
                requestPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            .setNegativeButton(R.string.dialog_button_cancel, null)
            .show()
    }


    /*
     * Defines the ActivityResultLaunchers for camera access and device admin
     */
    private val cameraPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        runFirstLaunchSetup()
        if (bound) updateStatusViews()
    }
    private val deviceAdminLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        if (bound) updateStatusViews()
    }
    /*
     * End of declaration
     */


    /*
     * Defines the ActivityResultLauncher for requesting notification permission
     */
    private val requestPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted: Boolean ->
        if (isGranted) {
            // notification permission is granted
            toggleMainButtonState()
        } else {
            Toast.makeText(requireContext(), getString(R.string.toast_message_notification_permission_denied), Toast.LENGTH_LONG).show()
        }
    }
    /*
     * End of declaration
     */


    /*
     * Defines AuthenticationCallback that handles results of authentication
     */
    private val authenticationCallback: BiometricPrompt.AuthenticationCallback by lazy {
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                super.onAuthenticationError(errorCode, errString)
                Toast.makeText(requireContext(), getString(R.string.toast_message_authentication_error, errString), Toast.LENGTH_SHORT).show()
            }

            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                super.onAuthenticationSucceeded(result)
                toggleMainButtonState()
                Toast.makeText(requireContext(), getString(R.string.toast_message_authentication_success), Toast.LENGTH_SHORT).show()
            }

            override fun onAuthenticationFailed() {
                super.onAuthenticationFailed()
                Toast.makeText(requireContext(), getString(R.string.toast_message_authentication_failed), Toast.LENGTH_SHORT).show()
            }
        }
    }
    /*
     * End of declaration
     */


    /*
     * Defines BroadcastReceiver that handles Keys.ACTION_DEVICE_STATE_CHANGED
     */
    private val deviceStateChangedReceiver by lazy {
        object:  BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.hasExtra(Keys.EXTRA_DEVICE_PLUGGED_IN)) {
                    deviceIsPluggedIn = intent.getBooleanExtra(Keys.EXTRA_DEVICE_PLUGGED_IN, false)
                    updateStatusViews()
                }
            }
        }
    }
    /*
     * End of declaration
     */


    /*
     * Defines callbacks for service binding, passed to bindService()
     */
    private val connection by lazy {
        object : ServiceConnection {
            override fun onServiceConnected(className: ComponentName, service: IBinder) {
                bound = true
                // get reference to service
                val binder = service as GuardService.LocalBinder
                guardService = binder.service
                // start listening for device state changes (like changes in charging state)
                LocalBroadcastManager.getInstance(requireContext()).registerReceiver(deviceStateChangedReceiver, IntentFilter(Keys.ACTION_DEVICE_STATE_CHANGED))
                // get plugged in state and update views if necessary
                isArmed = guardService.isArmed
                deviceIsPluggedIn = guardService.deviceIsPluggedIn
                updateStatusViews()
            }
            override fun onServiceDisconnected(arg0: ComponentName) {
                // service has crashed, or was killed by the system
                LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(deviceStateChangedReceiver)
            }
        }
    }
    /*
     * End of declaration
     */

}