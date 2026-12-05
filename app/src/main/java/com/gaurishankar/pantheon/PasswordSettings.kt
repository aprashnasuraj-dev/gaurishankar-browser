package com.gaurishankar.pantheon

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.provider.Settings
import android.view.autofill.AutofillManager

/** Credentials remain with the Android-selected autofill provider; never in Shield logs/storage. */
internal fun showPasswordSettings(activity: Activity) {
    val enabled = activity.getSystemService(AutofillManager::class.java)?.isEnabled == true
    AlertDialog.Builder(activity)
        .setTitle("Passwords and autofill")
        .setMessage(
            (if (enabled) "Android autofill is enabled." else "No active Android autofill service detected.") +
                "\n\nSelect a trusted password manager in Android Settings (search for Autofill or Passwords). " +
                "The provider controls save/update prompts and fills credentials with your approval. " +
                "Website sign-in persistence separately depends on its cookies and session policy. " +
                "Prime and Echo use separate browser storage; passwords are not copied between engines by Pantheon."
        )
        .setPositiveButton("Android settings") { _, _ -> activity.startActivity(Intent(Settings.ACTION_SETTINGS)) }
        .setNegativeButton("Close", null)
        .show()
}
