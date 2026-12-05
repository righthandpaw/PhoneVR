/* (C)2026 */
package viritualisres.phonevr;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.SwitchCompat;
import com.google.ar.core.ArCoreApk;

/**
 * The settings screen shown from the start screen, before VR starts. Every change is saved at once
 * to the "settings" preferences and read by ALVRActivity when VR starts.
 */
public class SettingsActivity extends AppCompatActivity {

    private static final String TAG = "PVR-Settings";

    // The same file ALVRActivity already uses for max_brightness.
    static final String PREFS = "settings";

    static final String KEY_ARCORE_ENABLED = "arcore_enabled";
    static final String KEY_FOV_SCALE = "fov_scale";
    static final String KEY_FLOOR_MODE = "floor_mode";
    static final String KEY_UPSCALING_ENABLED = "upscaling_enabled";
    static final String KEY_LOW_LATENCY_DECODER = "low_latency_decoder";

    static final boolean DEFAULT_ARCORE_ENABLED = true;
    static final float DEFAULT_FOV_SCALE = 0.8f;
    static final int DEFAULT_FLOOR_MODE = 2;
    static final boolean DEFAULT_UPSCALING_ENABLED = true;
    static final boolean DEFAULT_LOW_LATENCY_DECODER = true;

    // The slider covers 60% .. 100% in 1% steps (progress 0 .. 40).
    private static final int FOV_MIN_PERCENT = 60;
    private static final int FOV_MAX_PERCENT = 100;

    // ARCore's availability check can need a moment the first time (it may ask Google Play). While
    // it says "checking", ask again every ARCORE_RECHECK_MS, at most ARCORE_RECHECK_MAX times.
    private static final long ARCORE_RECHECK_MS = 200;
    private static final int ARCORE_RECHECK_MAX = 50; // 10 seconds

    /** Whether ARCore position tracking can be used on this phone. */
    enum ArCoreState {
        /** Supported and Google Play Services for AR is installed. */
        USABLE,
        /** The phone supports ARCore but Google Play Services for AR is missing or too old. */
        NOT_INSTALLED,
        /** The phone does not support ARCore at all. */
        UNSUPPORTED,
        /** ARCore is still working it out; ask again shortly. */
        CHECKING,
        /** The check failed (e.g. no network). Not treated as missing: the switch stays usable. */
        UNKNOWN
    }

    /** Asks ARCore whether it can run here. Quick; safe to call on the main thread. */
    static ArCoreState checkArCore(Context context) {
        ArCoreApk.Availability availability;
        try {
            availability = ArCoreApk.getInstance().checkAvailability(context);
        } catch (Throwable t) {
            Log.w(TAG, "ARCore availability check failed", t);
            return ArCoreState.UNKNOWN;
        }
        Log.i(TAG, "ARCore availability: " + availability);
        switch (availability) {
            case SUPPORTED_INSTALLED:
                return ArCoreState.USABLE;
            case SUPPORTED_NOT_INSTALLED:
            case SUPPORTED_APK_TOO_OLD:
                return ArCoreState.NOT_INSTALLED;
            case UNSUPPORTED_DEVICE_NOT_CAPABLE:
                return ArCoreState.UNSUPPORTED;
            case UNKNOWN_CHECKING:
                return ArCoreState.CHECKING;
            default: // UNKNOWN_ERROR, UNKNOWN_TIMED_OUT
                return ArCoreState.UNKNOWN;
        }
    }

    /** True when ARCore is known to be missing, so it must not be used whatever the setting. */
    static boolean isArCoreKnownMissing(ArCoreState state) {
        return state == ArCoreState.NOT_INSTALLED || state == ArCoreState.UNSUPPORTED;
    }

    private SharedPreferences prefs;
    private TextView fovValue;
    private SwitchCompat arcoreSwitch;
    private TextView arcoreHint;
    private Spinner floorSpinner;
    // Saves the ARCore switch and greys the floor mode drop-down out when ARCore is off.
    private final android.widget.CompoundButton.OnCheckedChangeListener arcoreListener =
            (button, isChecked) -> {
                prefs.edit().putBoolean(KEY_ARCORE_ENABLED, isChecked).apply();
                updateFloorSpinner();
            };
    private final Handler handler = new Handler(Looper.getMainLooper());
    private int arcoreRechecks = 0;
    private final Runnable arcoreCheck = this::updateArCoreSwitch;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);

        // ARCore on/off. Whether it can be switched on at all is decided in onResume (see
        // updateArCoreSwitch), so installing ARCore and coming back here unlocks it.
        arcoreSwitch = findViewById(R.id.settings_arcore_switch);
        arcoreHint = findViewById(R.id.settings_arcore_hint);
        arcoreSwitch.setChecked(prefs.getBoolean(KEY_ARCORE_ENABLED, DEFAULT_ARCORE_ENABLED));
        arcoreSwitch.setOnCheckedChangeListener(arcoreListener);

        // Field of view slider
        fovValue = findViewById(R.id.settings_fov_value);
        SeekBar fovSeek = findViewById(R.id.settings_fov_seekbar);
        fovSeek.setMax(FOV_MAX_PERCENT - FOV_MIN_PERCENT);
        int percent = Math.round(prefs.getFloat(KEY_FOV_SCALE, DEFAULT_FOV_SCALE) * 100f);
        percent = Math.max(FOV_MIN_PERCENT, Math.min(FOV_MAX_PERCENT, percent));
        fovSeek.setProgress(percent - FOV_MIN_PERCENT);
        showFovPercent(percent);
        fovSeek.setOnSeekBarChangeListener(
                new SeekBar.OnSeekBarChangeListener() {
                    @Override
                    public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                        int p = FOV_MIN_PERCENT + progress;
                        showFovPercent(p);
                        if (fromUser) {
                            prefs.edit().putFloat(KEY_FOV_SCALE, p / 100f).apply();
                        }
                    }

                    @Override
                    public void onStartTrackingTouch(SeekBar bar) {}

                    @Override
                    public void onStopTrackingTouch(SeekBar bar) {}
                });

        // Floor (height) mode
        floorSpinner = findViewById(R.id.settings_floor_spinner);
        ArrayAdapter<CharSequence> adapter =
                ArrayAdapter.createFromResource(
                        this, R.array.floor_mode_choices, android.R.layout.simple_spinner_item);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        floorSpinner.setAdapter(adapter);
        int mode = prefs.getInt(KEY_FLOOR_MODE, DEFAULT_FLOOR_MODE);
        floorSpinner.setSelection(Math.max(0, Math.min(adapter.getCount() - 1, mode)));
        floorSpinner.setOnItemSelectedListener(
                new AdapterView.OnItemSelectedListener() {
                    @Override
                    public void onItemSelected(
                            AdapterView<?> parent, View view, int position, long id) {
                        prefs.edit().putInt(KEY_FLOOR_MODE, position).apply();
                    }

                    @Override
                    public void onNothingSelected(AdapterView<?> parent) {}
                });

        // Client-side upscaling on/off
        SwitchCompat upscalingSwitch = findViewById(R.id.settings_upscaling_switch);
        upscalingSwitch.setChecked(
                prefs.getBoolean(KEY_UPSCALING_ENABLED, DEFAULT_UPSCALING_ENABLED));
        upscalingSwitch.setOnCheckedChangeListener(
                (button, isChecked) ->
                        prefs.edit().putBoolean(KEY_UPSCALING_ENABLED, isChecked).apply());

        // Low-latency video decoding on/off
        SwitchCompat lowLatencySwitch = findViewById(R.id.settings_low_latency_switch);
        lowLatencySwitch.setChecked(
                prefs.getBoolean(KEY_LOW_LATENCY_DECODER, DEFAULT_LOW_LATENCY_DECODER));
        lowLatencySwitch.setOnCheckedChangeListener(
                (button, isChecked) ->
                        prefs.edit().putBoolean(KEY_LOW_LATENCY_DECODER, isChecked).apply());
    }

    @Override
    protected void onResume() {
        super.onResume();
        arcoreRechecks = 0;
        updateArCoreSwitch();
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(arcoreCheck);
    }

    /**
     * Greys out the ARCore switch (shown as off) when ARCore is missing on this phone. The saved
     * setting is left alone, so it comes back as it was if ARCore is installed later.
     */
    private void updateArCoreSwitch() {
        ArCoreState state = checkArCore(this);
        if (state == ArCoreState.CHECKING && arcoreRechecks < ARCORE_RECHECK_MAX) {
            arcoreRechecks++;
            handler.postDelayed(arcoreCheck, ARCORE_RECHECK_MS);
            return;
        }

        boolean missing = isArCoreKnownMissing(state);
        boolean checked = !missing && prefs.getBoolean(KEY_ARCORE_ENABLED, DEFAULT_ARCORE_ENABLED);
        // Change the switch without the listener, so the saved setting is not overwritten.
        arcoreSwitch.setOnCheckedChangeListener(null);
        arcoreSwitch.setChecked(checked);
        arcoreSwitch.setOnCheckedChangeListener(arcoreListener);
        arcoreSwitch.setEnabled(!missing);
        updateFloorSpinner();

        if (state == ArCoreState.UNSUPPORTED) {
            arcoreHint.setText(R.string.settings_arcore_unsupported);
        } else if (state == ArCoreState.NOT_INSTALLED) {
            arcoreHint.setText(R.string.settings_arcore_not_installed);
        } else {
            arcoreHint.setText(R.string.settings_arcore_hint);
        }
    }

    /**
     * The floor (height) mode only matters when ARCore is in use, so the drop-down is greyed out
     * when ARCore is missing on this phone or switched off. Its saved choice is kept either way.
     */
    private void updateFloorSpinner() {
        floorSpinner.setEnabled(arcoreSwitch.isEnabled() && arcoreSwitch.isChecked());
    }

    private void showFovPercent(int percent) {
        fovValue.setText(percent + "%");
    }
}
