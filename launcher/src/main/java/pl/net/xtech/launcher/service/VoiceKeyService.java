package pl.net.xtech.launcher.service;

import android.accessibilityservice.AccessibilityService;
import android.content.Intent;
import android.view.KeyEvent;
import android.view.accessibility.AccessibilityEvent;

public class VoiceKeyService extends AccessibilityService {

    public static final String ACTION_VOICE_ASSIST = "pl.net.xtech.launcher.VOICE_ASSIST";

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {}

    @Override
    public void onInterrupt() {}

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_VOICE_ASSIST
                && event.getAction() == KeyEvent.ACTION_DOWN
                && event.getRepeatCount() == 0) {
            Intent intent = new Intent(ACTION_VOICE_ASSIST);
            intent.setPackage(getPackageName());
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            intent.setClass(this, pl.net.xtech.launcher.HomeActivity.class);
            startActivity(intent);
            return true;
        }
        return super.onKeyEvent(event);
    }
}
