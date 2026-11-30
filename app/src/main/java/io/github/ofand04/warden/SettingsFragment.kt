package io.github.ofand04.warden

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import androidx.navigation.ui.setupWithNavController
import androidx.preference.EditTextPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.transition.MaterialSharedAxis
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext


/*
 * SettingsFragment class
 */
class SettingsFragment: PreferenceFragmentCompat() {

    /* Define log tag */
    private val TAG: String = SettingsFragment::class.java.simpleName


    /* Main class variables */
    private lateinit var toolbar: MaterialToolbar
    private lateinit var preferenceBotToken: EditTextPreference
    private lateinit var preferenceChatId: EditTextPreference
    private lateinit var preferenceFindChat: Preference
    private lateinit var preferenceTestSelfies: Preference
    private lateinit var preferenceTestSiren: Preference
    private lateinit var preferenceEventLog: Preference
    private lateinit var preferenceAppVersion: Preference
    private lateinit var preferenceAuthor: Preference
    private var sirenTesting: Boolean = false
    private var busy: Boolean = false


    /* Overrides onViewCreated from PreferenceFragmentCompat */
    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // use material shared axis transitions
        enterTransition = MaterialSharedAxis(MaterialSharedAxis.X, /* forward= */ true)
        returnTransition = MaterialSharedAxis(MaterialSharedAxis.X, /* forward= */ false)

        // set up toolbar
        toolbar = view.findViewById<MaterialToolbar>(R.id.toolbar)
        val navController = findNavController()
        toolbar.setupWithNavController(navController)
    }


    /* Overrides onCreatePreferences from PreferenceFragmentCompat */
    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {

        val screen = preferenceManager.createPreferenceScreen(preferenceManager.context)

        // set up "Bot token" preference
        preferenceBotToken = EditTextPreference(requireContext())
        preferenceBotToken.title = getString(R.string.pref_bot_token_title)
        preferenceBotToken.setIcon(R.drawable.ic_info_24dp)
        preferenceBotToken.key = Keys.PREF_BOT_TOKEN
        preferenceBotToken.dialogTitle = getString(R.string.pref_bot_token_title)
        preferenceBotToken.setOnBindEditTextListener { editText ->
            editText.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            editText.setSelection(editText.text.length)
        }
        preferenceBotToken.summaryProvider = Preference.SummaryProvider<EditTextPreference> { pref ->
            val value = pref.text.orEmpty().trim()
            if (value.isEmpty()) getString(R.string.pref_bot_token_not_set) else "••••••••" + value.takeLast(4)
        }

        // set up "Chat id" preference
        preferenceChatId = EditTextPreference(requireContext())
        preferenceChatId.title = getString(R.string.pref_chat_id_title)
        preferenceChatId.setIcon(R.drawable.ic_info_24dp)
        preferenceChatId.key = Keys.PREF_CHAT_ID
        preferenceChatId.dialogTitle = getString(R.string.pref_chat_id_title)
        preferenceChatId.setOnBindEditTextListener { editText ->
            editText.inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
            editText.setSelection(editText.text.length)
        }
        preferenceChatId.summaryProvider = Preference.SummaryProvider<EditTextPreference> { pref ->
            val value = pref.text.orEmpty().trim()
            if (value.isEmpty()) getString(R.string.pref_chat_id_not_set) else value
        }

        // set up "Find my chat" preference
        preferenceFindChat = Preference(requireContext())
        preferenceFindChat.title = getString(R.string.pref_find_chat_title)
        preferenceFindChat.setIcon(R.drawable.ic_cable_24dp)
        preferenceFindChat.summary = getString(R.string.pref_find_chat_summary)
        preferenceFindChat.setOnPreferenceClickListener {
            findChat()
            return@setOnPreferenceClickListener true
        }

        // set up "Send test selfies" preference
        preferenceTestSelfies = Preference(requireContext())
        preferenceTestSelfies.title = getString(R.string.pref_test_selfies_title)
        preferenceTestSelfies.setIcon(R.drawable.ic_check_passed_24dp)
        preferenceTestSelfies.summary = getString(R.string.pref_test_selfies_summary)
        preferenceTestSelfies.setOnPreferenceClickListener {
            testSelfies()
            return@setOnPreferenceClickListener true
        }

        // set up "Test siren" preference
        preferenceTestSiren = Preference(requireContext())
        preferenceTestSiren.title = getString(R.string.pref_test_siren_title)
        preferenceTestSiren.setIcon(R.drawable.ic_volume_up_24dp)
        preferenceTestSiren.summary = getString(R.string.pref_test_siren_summary)
        preferenceTestSiren.setOnPreferenceClickListener {
            testSiren()
            return@setOnPreferenceClickListener true
        }

        // set up "Event log" preference
        preferenceEventLog = Preference(requireContext())
        preferenceEventLog.title = getString(R.string.pref_event_log_title)
        preferenceEventLog.setIcon(R.drawable.ic_bug_report_24dp)
        preferenceEventLog.summary = getString(R.string.pref_event_log_summary)
        preferenceEventLog.setOnPreferenceClickListener {
            showEventLog()
            return@setOnPreferenceClickListener true
        }

        // set up "App Version" preference
        preferenceAppVersion = Preference(requireContext())
        preferenceAppVersion.title = getString(R.string.pref_app_version_title)
        preferenceAppVersion.setIcon(R.drawable.ic_info_24dp)
        preferenceAppVersion.summary = "${getString(R.string.pref_app_version_summary)} ${BuildConfig.VERSION_NAME}"
        preferenceAppVersion.setOnPreferenceClickListener {
            // copy to clipboard
            val clip: ClipData = ClipData.newPlainText("simple text", preferenceAppVersion.summary)
            val cm: ClipboardManager = preferenceManager.context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(clip)
            Toast.makeText(requireContext(), R.string.toast_message_copied_to_clipboard, Toast.LENGTH_LONG).show()
            return@setOnPreferenceClickListener true
        }

        // set up "Author" preference
        preferenceAuthor = Preference(requireContext())
        preferenceAuthor.title = getString(R.string.pref_author_title)
        preferenceAuthor.setIcon(R.drawable.ic_help_icon_24dp)
        preferenceAuthor.summary = getString(R.string.pref_author_summary)
        preferenceAuthor.setOnPreferenceClickListener {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Keys.URL_AUTHOR)))
            } catch (e: Exception) {
                Toast.makeText(requireContext(), R.string.toast_message_unable_to_open_settings, Toast.LENGTH_SHORT).show()
            }
            return@setOnPreferenceClickListener true
        }

        // categories are attached to the screen first, then filled
        val categoryTelegram = PreferenceCategory(requireContext())
        categoryTelegram.title = getString(R.string.pref_telegram_title)
        screen.addPreference(categoryTelegram)
        categoryTelegram.addPreference(preferenceBotToken)
        categoryTelegram.addPreference(preferenceChatId)
        categoryTelegram.addPreference(preferenceFindChat)
        categoryTelegram.addPreference(preferenceTestSelfies)

        val categoryTools = PreferenceCategory(requireContext())
        categoryTools.title = getString(R.string.pref_tools_title)
        screen.addPreference(categoryTools)
        categoryTools.addPreference(preferenceTestSiren)
        categoryTools.addPreference(preferenceEventLog)

        val categoryAbout = PreferenceCategory(requireContext())
        categoryAbout.title = getString(R.string.pref_about_title)
        screen.addPreference(categoryAbout)
        categoryAbout.addPreference(preferenceAppVersion)
        categoryAbout.addPreference(preferenceAuthor)

        preferenceScreen = screen
    }


    /* Reads the chat id from the latest message sent to the bot */
    private fun findChat() {
        val token = readPreferences().getString(Keys.PREF_BOT_TOKEN, "").orEmpty().trim()
        if (token.isEmpty()) {
            toast(getString(R.string.toast_message_telegram_missing))
            return
        }
        if (busy) return
        busy = true
        toast(getString(R.string.toast_message_working))
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val (chatId, note) = withContext(Dispatchers.IO) { Telegram.findChatId(token) }
                if (chatId != null) preferenceChatId.text = chatId
                toast(note)
            } finally {
                busy = false
            }
        }
    }


    /* Takes a photo with each camera and sends them to the Telegram chat */
    private fun testSelfies() {
        val prefs = readPreferences()
        val token = prefs.getString(Keys.PREF_BOT_TOKEN, "").orEmpty().trim()
        val chatId = prefs.getString(Keys.PREF_CHAT_ID, "").orEmpty().trim()
        if (token.isEmpty() || chatId.isEmpty()) {
            toast(getString(R.string.toast_message_telegram_missing))
            return
        }
        if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            return
        }
        if (busy) return
        busy = true
        toast(getString(R.string.toast_message_working))
        viewLifecycleOwner.lifecycleScope.launch {
            val camera = SelfieCamera(requireContext())
            try {
                val shots = camera.captureAll()
                if (shots.isEmpty()) {
                    toast(getString(R.string.toast_test_no_photo))
                } else {
                    val result = withContext(Dispatchers.IO) {
                        Telegram.sendPhotos(token, chatId, shots, "Warden test")
                    }
                    EventLog.d(TAG, "test selfies: ${shots.size} photo(s) ${if (result.ok) "sent" else "failed (${result.detail})"}")
                    toast(if (result.ok) getString(R.string.toast_test_sent, shots.size) else getString(R.string.toast_test_failed, result.detail))
                }
            } finally {
                camera.close()
                busy = false
            }
        }
    }


    /* Plays the siren for eight seconds at full alarm volume */
    private fun testSiren() {
        if (sirenTesting) return
        sirenTesting = true
        val context = requireContext().applicationContext
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val savedVolume = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
        try {
            audioManager.setStreamVolume(AudioManager.STREAM_ALARM, audioManager.getStreamMaxVolume(AudioManager.STREAM_ALARM), 0)
        } catch (e: Exception) {
            EventLog.d(TAG, "siren test: volume change refused")
        }
        val player = MediaPlayer()
        try {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .build()
            )
            player.setDataSource(context, Uri.parse("android.resource://${context.packageName}/${R.raw.warden_siren}"))
            player.isLooping = true
            player.setOnPreparedListener { it.start() }
            player.setOnErrorListener { _, what, extra ->
                EventLog.d(TAG, "siren test: player error what=$what extra=$extra")
                true
            }
            player.prepareAsync()
        } catch (e: Exception) {
            EventLog.d(TAG, "siren test failed: ${e.javaClass.simpleName} ${e.message}")
        }
        toast(getString(R.string.toast_siren_playing))
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                delay(8000)
            } finally {
                try { player.stop() } catch (e: Exception) { }
                player.release()
                try { audioManager.setStreamVolume(AudioManager.STREAM_ALARM, savedVolume, 0) } catch (e: Exception) { }
                sirenTesting = false
            }
        }
    }


    /* Shows the latest events of the guard */
    private fun showEventLog() {
        val text = EventLog.lines.value.takeLast(60).joinToString("\n").ifEmpty { getString(R.string.dialog_event_log_empty) }
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.dialog_event_log_title)
            .setMessage(text)
            .setPositiveButton(R.string.dialog_button_copy) { _, _ ->
                val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Warden log", EventLog.dump()))
                toast(getString(R.string.toast_message_copied_to_clipboard))
            }
            .setNeutralButton(R.string.dialog_button_clear) { _, _ -> EventLog.clear() }
            .setNegativeButton(R.string.dialog_button_close, null)
            .show()
    }


    private fun readPreferences(): SharedPreferences = PreferenceManager.getDefaultSharedPreferences(requireContext())


    private fun toast(message: String) {
        Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
    }


    /*
     * Camera permission for the selfie test
     */
    private val cameraPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) testSelfies() else toast(getString(R.string.toast_message_camera_needed))
    }
    /*
     * End of declaration
     */

}
