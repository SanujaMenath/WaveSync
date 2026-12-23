
package com.wavesync.app.audio

import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract

class AudioFilePicker : ActivityResultContract<Unit, Uri?>() {

    override fun createIntent(
        context: android.content.Context,
        input: Unit
    ): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
        }
    }

    override fun parseResult(
        resultCode: Int,
        intent: Intent?
    ): Uri? {
        return if (resultCode == android.app.Activity.RESULT_OK) {
            intent?.data
        } else {
            null
        }
    }
}
