package org.example.codexdock
import android.os.Bundle
import android.view.WindowManager
import com.journeyapps.barcodescanner.CaptureActivity
class SecureCaptureActivity: CaptureActivity(){override fun onCreate(savedInstanceState:Bundle?){if(BuildConfig.SCREENSHOT_PROTECTION)window.addFlags(WindowManager.LayoutParams.FLAG_SECURE);super.onCreate(savedInstanceState)}}
