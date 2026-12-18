package app.splitdeck;

import android.app.Activity;
import android.os.Bundle;
import android.text.InputType;
import android.util.Log;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.widget.EditText;

/** The "other app" in split screen: logs the input it receives. In Java as the test APK has no Kotlin library. */
public class Probe extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        EditText text = new EditText(this);
        text.setFitsSystemWindows(true);
        text.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        setContentView(text);
        Log.i("Probe", "created");
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        Log.i("Probe", e.toString().split(", flags")[0] + " repeat=" + e.getRepeatCount() + " " + e.getDevice().getName());
        return super.dispatchKeyEvent(e);
    }

    @Override public boolean dispatchTouchEvent(MotionEvent e) { return log(e) && super.dispatchTouchEvent(e); }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) { return log(e) && super.dispatchGenericMotionEvent(e); }
    @Override public void onWindowFocusChanged(boolean hasFocus) { Log.i("Probe", "focus=" + hasFocus); }

    private static boolean log(MotionEvent e) {
        Log.i("Probe", MotionEvent.actionToString(e.getAction()) + " " + (int) e.getX() + "," + (int) e.getY()
                + " buttons=" + e.getButtonState() + " scroll=" + e.getAxisValue(MotionEvent.AXIS_VSCROLL)
                + " source=" + Integer.toHexString(e.getSource()) + " " + e.getDevice().getName());
        return true;
    }
}
