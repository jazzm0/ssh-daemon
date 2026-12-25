package com.sshdaemon;

import static android.text.TextUtils.TruncateAt.END;
import static com.sshdaemon.sshd.SshDaemon.ACTION_SERVICE_STATE_CHANGED;
import static com.sshdaemon.sshd.SshDaemon.AUTHORIZED_KEY_PATH;
import static com.sshdaemon.sshd.SshDaemon.NOTIFICATION_ID;
import static com.sshdaemon.sshd.SshDaemon.getFingerPrints;
import static com.sshdaemon.sshd.SshDaemon.publicKeyAuthenticationExists;
import static com.sshdaemon.sshd.SshPassword.getRandomString;
import static com.sshdaemon.util.ExternalStorage.getAllStorageLocations;
import static com.sshdaemon.util.ExternalStorage.getRootPath;
import static com.sshdaemon.util.ExternalStorage.hasMultipleStorageLocations;
import static com.sshdaemon.util.TextViewHelper.createTextView;
import static java.util.Objects.isNull;

import android.Manifest;
import android.app.NotificationManager;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.PowerManager;
import android.provider.Settings;
import android.view.View;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.android.material.switchmaterial.SwitchMaterial;
import com.google.android.material.textfield.TextInputEditText;
import com.sshdaemon.net.NetworkChangeReceiver;
import com.sshdaemon.sshd.SshDaemon;
import com.sshdaemon.sshd.SshFingerprint;
import com.sshdaemon.sshd.SshPublicKeyAuthenticator;
import com.sshdaemon.util.PasswordStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class MainActivity extends AppCompatActivity {

    private static final String START_ON_LAUNCH_KEY = "start_on_launch";

    private String selectedInterface;
    private ViewHolder views;
    private final PasswordStore passwordStore = new PasswordStore();
    private final BroadcastReceiver serviceStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            updateViews();
        }
    };

    // ViewHolder pattern to cache view references
    private static class ViewHolder {
        final Spinner networkInterfaceSpinner;
        final EditText portValue;
        final EditText userValue;
        final EditText passwordValue;
        final Spinner sftpPaths;
        final View generate;
        final SwitchMaterial passwordAuthenticationEnabled;
        final SwitchMaterial readonly;
        final SwitchMaterial keepScreenOn;
        final SwitchMaterial startOnLaunch;
        final ImageView keyBasedAuthentication;
        final FloatingActionButton startStopAction;
        final androidx.cardview.widget.CardView serverStatusCard;
        final TextView serverStatusSummary;
        final LinearLayout serverFingerprints;
        final View passwordLayout;
        final View userLayout;

        ViewHolder(MainActivity activity) {
            networkInterfaceSpinner = activity.findViewById(R.id.network_interface_spinner);
            portValue = activity.findViewById(R.id.port_value);
            userValue = activity.findViewById(R.id.user_value);
            passwordValue = activity.findViewById(R.id.password_value);
            sftpPaths = activity.findViewById(R.id.sftp_paths);
            generate = activity.findViewById(R.id.generate);
            passwordAuthenticationEnabled = activity.findViewById(R.id.password_authentication_enabled);
            readonly = activity.findViewById(R.id.readonly_switch);
            keepScreenOn = activity.findViewById(R.id.keep_screen_on_switch);
            startOnLaunch = activity.findViewById(R.id.start_on_launch_switch);
            keyBasedAuthentication = activity.findViewById(R.id.key_based_authentication);
            startStopAction = activity.findViewById(R.id.start_stop_action);
            serverStatusCard = activity.findViewById(R.id.server_status_card);
            serverStatusSummary = activity.findViewById(R.id.server_status_summary);
            serverFingerprints = activity.findViewById(R.id.server_fingerprints);
            passwordLayout = activity.findViewById(R.id.password_layout);
            userLayout = activity.findViewById(R.id.user_layout);
        }
    }

    // UI State Management
    private void enableViews(boolean enable) {
        setupBasicViewStates(enable);
        configureSpinnerVisibility();
        configureAuthenticationViews(enable);
        updateActionButton(enable);
        updateServerStatusDisplay(enable);
    }

    private void setupBasicViewStates(boolean enable) {
        views.networkInterfaceSpinner.setEnabled(enable);
        views.portValue.setEnabled(enable);
        views.userValue.setEnabled(enable);
        views.passwordValue.setEnabled(enable);
        views.sftpPaths.setEnabled(enable);
        views.generate.setClickable(enable);
        views.readonly.setEnabled(enable);
        views.keepScreenOn.setEnabled(enable);
        views.startOnLaunch.setEnabled(enable);
    }

    private void configureSpinnerVisibility() {
        int visibility = hasMultipleStorageLocations(this) ? View.VISIBLE : View.GONE;
        views.sftpPaths.setVisibility(visibility);
        createSpinnerAdapter(views.sftpPaths);
    }

    private void configureAuthenticationViews(boolean enable) {
        boolean hasPublicKey = publicKeyAuthenticationExists();
        int keyIcon = hasPublicKey ? R.drawable.key_black_24dp : R.drawable.key_off_black_24dp;
        views.keyBasedAuthentication.setImageResource(keyIcon);

        if (hasPublicKey) {
            handlePublicKeyAuthentication(enable);
        } else {
            handleNoPublicKeyAuthentication(enable);
        }
    }

    private void handlePublicKeyAuthentication(boolean enable) {
        if (views.passwordAuthenticationEnabled.isChecked()) {
            setPasswordGroupVisibility(View.VISIBLE);
            enablePasswordAuthentication(enable, true);
        } else {
            setPasswordGroupVisibility(View.GONE);
            enablePasswordAuthentication(enable, false);
        }
    }

    private void handleNoPublicKeyAuthentication(boolean enable) {
        setPasswordGroupVisibility(View.VISIBLE);
        enablePasswordAuthentication(enable && publicKeyAuthenticationExists(), true);
    }

    private void updateActionButton(boolean enable) {
        int iconResource = enable ? R.drawable.play_arrow_black_24dp : R.drawable.pause_black_24dp;
        views.startStopAction.setImageResource(iconResource);
    }

    // Authentication Management
    private void setPasswordGroupVisibility(int visibility) {
        views.userLayout.setVisibility(visibility);
        views.passwordLayout.setVisibility(visibility);
        views.generate.setVisibility(visibility);
    }

    private void enablePasswordAuthentication(boolean enabled, boolean activated) {
        views.passwordAuthenticationEnabled.setEnabled(enabled);
        views.passwordAuthenticationEnabled.setChecked(activated);
        views.passwordAuthenticationEnabled.setActivated(activated);
    }

    // Server Status Management
    private void updateServerStatusDisplay(boolean enable) {
        if (!enable) {
            String statusText = getServerStatusText();
            views.serverStatusSummary.setText(statusText);
            views.serverStatusCard.setVisibility(View.VISIBLE);
        } else {
            views.serverStatusCard.setVisibility(View.GONE);
        }
    }

    private String getServerStatusText() {
        if (selectedInterface == null) {
            return buildAllInterfacesStatusText();
        } else {
            return "Server active on: " + selectedInterface;
        }
    }

    private String buildAllInterfacesStatusText() {
        var activeInterfaces = getActiveNetworkInterfaces();
        if (activeInterfaces.isEmpty()) {
            return "Server active on all available interfaces";
        } else {
            int count = activeInterfaces.size();
            String interfaceList = String.join(", ", activeInterfaces);
            String plural = count > 1 ? "s" : "";
            return "Server active on: " + interfaceList + " (" + count + " interface" + plural + ")";
        }
    }

    private List<String> getActiveNetworkInterfaces() {
        var adapter = (ArrayAdapter<String>) views.networkInterfaceSpinner.getAdapter();
        List<String> activeInterfaces = new ArrayList<>();

        if (adapter != null && adapter.getCount() > 1) {
            // Skip the first item which is "all interfaces"
            for (int i = 1; i < adapter.getCount(); i++) {
                activeInterfaces.add(adapter.getItem(i));
            }
        }
        return activeInterfaces;
    }

    // Fingerprint Management
    private void setFingerPrints(Map<SshFingerprint.DIGESTS, String> fingerPrints) {
        views.serverFingerprints.removeAllViews();
        addFingerprintHeader();
        addFingerprintEntries(fingerPrints);
    }

    private void addFingerprintHeader() {
        var headerText = createFingerprintHeaderTextView();
        var layoutParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
        );
        views.serverFingerprints.addView(headerText, layoutParams);
    }

    private TextView createFingerprintHeaderTextView() {
        var textView = new TextView(this);
        textView.setEllipsize(END);
        textView.setSingleLine();
        textView.setMaxLines(1);
        textView.setTextSize(11);
        textView.setText(R.string.fingerprints_label_text);
        textView.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
        ));
        textView.setTypeface(null, Typeface.BOLD);
        return textView;
    }

    private void addFingerprintEntries(Map<SshFingerprint.DIGESTS, String> fingerPrints) {
        var layoutParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.MATCH_PARENT
        );

        for (Map.Entry<SshFingerprint.DIGESTS, String> entry : fingerPrints.entrySet()) {
            var textView = createTextView(this, "(" + entry.getKey() + ") " + entry.getValue());
            views.serverFingerprints.addView(textView, layoutParams);
        }
    }

    // Spinner Management
    private void createSpinnerAdapter(Spinner sftpRootPaths) {
        if (isNull(sftpRootPaths.getSelectedItem())) {
            var adapter = new ArrayAdapter<>(this, R.layout.spinner_item, getAllStorageLocations(this));
            adapter.setDropDownViewResource(R.layout.spinner_dropdown_item);
            sftpRootPaths.setAdapter(adapter);
        }
    }

    // Preferences Management
    private void storeValues(String selectedInterface, String port, String user, String password,
                             boolean passwordAuthenticationEnabled, boolean readOnly, String sftpRootPath) {
        var editor = getPreferences(Context.MODE_PRIVATE).edit();

        editor.putString(getString(R.string.select_network_interface), selectedInterface);
        editor.putString(getString(R.string.default_port_value), port);
        editor.putString(getString(R.string.default_user_value), user);
        passwordStore.save(editor, password);
        // Older versions stored the password in plain text under this key.
        editor.remove(getString(R.string.default_password_value));
        editor.putString(getString(R.string.sftp_root_path), sftpRootPath);
        editor.putBoolean(getString(R.string.password_authentication_enabled), passwordAuthenticationEnabled);
        editor.putBoolean(getString(R.string.read_only), readOnly);
        editor.putBoolean(getString(R.string.keep_screen_on), views.keepScreenOn.isChecked());
        editor.putBoolean(START_ON_LAUNCH_KEY, views.startOnLaunch.isChecked());

        editor.apply();
    }

    private void restoreValues() {
        var preferences = getPreferences(Context.MODE_PRIVATE);

        restoreNetworkInterface(preferences);
        restoreTextFields(preferences);
        restoreSwitches(preferences);
        restoreSftpPath(preferences);
    }

    private void restoreNetworkInterface(android.content.SharedPreferences preferences) {
        setSelectedInterface(preferences.getString(getString(R.string.select_network_interface), null));
        var adapter = (ArrayAdapter<String>) views.networkInterfaceSpinner.getAdapter();
        var position = adapter.getPosition(selectedInterface);

        if (position >= 0) {
            views.networkInterfaceSpinner.setSelection(position);
        }
    }

    private void restoreTextFields(android.content.SharedPreferences preferences) {
        var defaultPort = getString(R.string.default_port_value);
        var defaultUser = getString(R.string.default_user_value);

        views.portValue.setText(preferences.getString(getString(R.string.default_port_value), defaultPort));
        views.userValue.setText(preferences.getString(getString(R.string.default_user_value), defaultUser));
        // Keep the generated password from initializeApp() only if none is stored yet.
        var password = passwordStore.load(preferences);
        if (password != null) {
            views.passwordValue.setText(password);
        }
    }

    private void restoreSwitches(android.content.SharedPreferences preferences) {
        views.passwordAuthenticationEnabled.setChecked(
                preferences.getBoolean(getString(R.string.password_authentication_enabled), true)
        );
        views.readonly.setChecked(
                preferences.getBoolean(getString(R.string.read_only), false)
        );
        views.keepScreenOn.setChecked(
                preferences.getBoolean(getString(R.string.keep_screen_on), false)
        );
        views.startOnLaunch.setChecked(preferences.getBoolean(START_ON_LAUNCH_KEY, false));
    }

    private void restoreSftpPath(android.content.SharedPreferences preferences) {
        createSpinnerAdapter(views.sftpPaths);
        var savedPath = preferences.getString(getString(R.string.sftp_root_path), "/");
        var adapter = (ArrayAdapter<String>) views.sftpPaths.getAdapter();
        var position = adapter.getPosition(savedPath);
        views.sftpPaths.setSelection(position);
    }

    // Permission Management
    private void setupPermissions() {
        setupStoragePermissions();
        setupNotificationPermissions();
        setupLocalNetworkPermissions();
    }

    private void setupStoragePermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !Environment.isExternalStorageManager()) {
            startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
        } else if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
        }
    }

    private void setupNotificationPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && !getSystemService(NotificationManager.class).areNotificationsEnabled()) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
        }
    }

    private void setupLocalNetworkPermissions() {
        // ACCESS_LOCAL_NETWORK is only required (and only exists) when targeting
        // Android 17 (SDK 37 / CINNAMON_BUN) or higher. On lower target SDKs local
        // network access is implicitly granted via the INTERNET permission.
        //
        // During the Local Network Protections rollout this permission is NOT a
        // standard "dangerous" runtime permission, so requestPermissions() does not
        // show a dialog. The user must grant it from the app's settings screen, so
        // show a rationale first explaining why, then route them there on confirm.
        //
        // This is only called from onCreate (a one-time entry point), so no guard is
        // needed to avoid re-prompting; onResume merely reacts via updateViews().
        if (!needsLocalNetworkPermission()) {
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(R.string.local_network_permission_title)
                .setMessage(R.string.local_network_permission_message)
                .setPositiveButton(R.string.local_network_permission_open_settings,
                        (d, w) -> openLocalNetworkPermissionSettings())
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void openLocalNetworkPermissionSettings() {
        Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
        intent.setData(Uri.fromParts("package", getPackageName(), null));
        startActivity(intent);
    }

    private boolean needsLocalNetworkPermission() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN
                && checkSelfPermission(Manifest.permission.ACCESS_LOCAL_NETWORK) != PackageManager.PERMISSION_GRANTED;
    }

    // Service Status Management
    private boolean isStarted() {
        return SshDaemon.isRunning();
    }

    private void updateViews() {
        enableViews(!isStarted());
        applyKeepScreenOn();
    }

    /**
     * Keeps the screen awake while the SSH/SFTP server is running and the user has
     * opted in. This prevents the device from locking mid-transfer, which on many
     * devices drops Wi-Fi into power-save mode and tanks throughput. The flag is a
     * window attribute (no permission required) and is cleared automatically once
     * the server stops or the toggle is turned off.
     */
    private void applyKeepScreenOn() {
        if (isStarted() && views.keepScreenOn.isChecked()) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    // Utility Methods
    private String getValue(EditText editText) {
        return editText.getText().toString().isEmpty() ?
                editText.getHint().toString() :
                editText.getText().toString();
    }

    // Lifecycle Methods
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.main_activity);

        views = new ViewHolder(this);
        setupNetworkChangeReceiver();
        setupPermissions();
        setupWindowInsets();
        // Only on a real launch: a recreated activity (e.g. rotation) has saved state.
        initializeApp(savedInstanceState == null);
    }

    private void setupNetworkChangeReceiver() {
        var connectivityManager = getSystemService(ConnectivityManager.class);
        connectivityManager.registerDefaultNetworkCallback(
                new NetworkChangeReceiver(views.networkInterfaceSpinner, connectivityManager, this)
        );
    }

    private void setupWindowInsets() {
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.root_layout), (view, insets) -> {
            var systemBarsInsets = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPadding(systemBarsInsets.left, systemBarsInsets.top,
                    systemBarsInsets.right, systemBarsInsets.bottom);
            return insets;
        });
    }

    private void initializeApp(boolean freshLaunch) {
        setFingerPrints(getFingerPrints());
        generateClicked(null);
        restoreValues();
        updateViews();
        if (freshLaunch && views.startOnLaunch.isChecked() && !isStarted()) {
            handleStartService();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        ContextCompat.registerReceiver(this, serviceStateReceiver,
                new IntentFilter(ACTION_SERVICE_STATE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED);
        restoreValues();
        updateViews();
    }

    @Override
    protected void onPause() {
        super.onPause();
        unregisterReceiver(serviceStateReceiver);
        // Persist edits even if the server is never started; onResume() restores them.
        storeCurrentValues();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        var notificationManager = getSystemService(NotificationManager.class);
        if (!isNull(notificationManager)) {
            notificationManager.cancel(NOTIFICATION_ID);
        }
    }

    // Public Interface Methods
    public void setSelectedInterface(String selectedInterface) {
        this.selectedInterface = selectedInterface;
    }

    // Click Handlers
    public void keyClicked(View view) {
        boolean exists = publicKeyAuthenticationExists();
        String path = getRootPath() + AUTHORIZED_KEY_PATH;

        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        if (exists) {
            // Show key count and path
            var authenticator = new SshPublicKeyAuthenticator();
            int keyCount = authenticator.loadKeysFromPath(path) ?
                    authenticator.getAuthorizedKeys().size() : 0;
            builder.setTitle(R.string.public_key_auth_configured_title)
                    .setMessage(getResources().getQuantityString(R.plurals.public_key_auth_configured_message, keyCount, keyCount, path))
                    .setPositiveButton(android.R.string.ok, null)
                    .setNeutralButton(R.string.copy_path, (d, w) -> {
                        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        clipboard.setPrimaryClip(ClipData.newPlainText("path", path));
                        Toast.makeText(this, R.string.path_copied, Toast.LENGTH_SHORT).show();
                    });
        } else {
            builder.setTitle(R.string.public_key_auth_not_configured_title)
                    .setMessage(getString(R.string.public_key_auth_not_configured_message, path))
                    .setPositiveButton(android.R.string.ok, null)
                    .setNeutralButton(R.string.copy_path, (d, w) -> {
                        ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                        clipboard.setPrimaryClip(ClipData.newPlainText("path", path));
                        Toast.makeText(this, R.string.path_copied, Toast.LENGTH_SHORT).show();
                    });
        }
        builder.show();
    }

    public void generateClicked(View view) {
        var passwordField = (TextInputEditText) views.passwordValue;
        passwordField.setText(getRandomString(6));
    }

    public void passwordSwitchClicked(View passwordAuthenticationEnabled) {
        var passwordSwitch = (SwitchMaterial) passwordAuthenticationEnabled;
        enablePasswordAuthentication(true, !passwordSwitch.isActivated());
        handlePublicKeyAuthentication(true);
    }

    public void startStopClicked(View view) {
        if (isStarted()) {
            handleStopService();
        } else {
            handleStartService();
        }
    }

    private void handleStopService() {
        enableViews(true);
        stopService();
    }

    private void handleStartService() {
        enableViews(false);
        setFingerPrints(getFingerPrints());

        storeCurrentValues();

        startService();
        maybePromptBatteryOptimizationExemption();
    }

    /**
     * Battery optimization (and OEM "battery savers" layered on top of it) can throttle
     * CPU and network for an app even while it runs a foreground service, which shows up
     * as transfers slowing down or stalling on real devices. Ask once, on the first server
     * start, and route the user to the system list. The direct-request intent is avoided
     * on purpose: it needs REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, which Play restricts.
     */
    private void maybePromptBatteryOptimizationExemption() {
        var powerManager = getSystemService(PowerManager.class);
        if (isNull(powerManager) || powerManager.isIgnoringBatteryOptimizations(getPackageName())) {
            return;
        }
        var preferences = getPreferences(MODE_PRIVATE);
        var promptedKey = getString(R.string.battery_optimization_prompted);
        if (preferences.getBoolean(promptedKey, false)) {
            return;
        }
        preferences.edit().putBoolean(promptedKey, true).apply();
        new AlertDialog.Builder(this)
                .setTitle(R.string.battery_optimization_title)
                .setMessage(R.string.battery_optimization_message)
                .setPositiveButton(R.string.local_network_permission_open_settings, (d, w) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                    } catch (android.content.ActivityNotFoundException e) {
                        openLocalNetworkPermissionSettings();
                    }
                })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void storeCurrentValues() {
        var serviceParams = collectServiceParameters();
        storeValues(selectedInterface, serviceParams.port, serviceParams.user, serviceParams.password,
                serviceParams.passwordAuthEnabled, serviceParams.readOnly, serviceParams.sftpRootPath);
    }

    private ServiceParameters collectServiceParameters() {
        var port = getValue(views.portValue);
        var user = getValue(views.userValue);
        var password = getValue(views.passwordValue);
        var sftpRootPath = views.sftpPaths.getSelectedItem().toString();
        var passwordAuthEnabled = views.passwordAuthenticationEnabled.isChecked();
        var readOnly = views.readonly.isChecked();

        return new ServiceParameters(port, user, password, sftpRootPath, passwordAuthEnabled, readOnly);
    }

    private record ServiceParameters(String port, String user, String password, String sftpRootPath,
                                     boolean passwordAuthEnabled, boolean readOnly) {
    }

    // Service Management
    public void startService() {
        // Configuration is persisted via storeValues() before this call; the service
        // reads it from preferences, so the intent is only a start trigger.
        ContextCompat.startForegroundService(this, new Intent(this, SshDaemon.class));
    }

    public void stopService() {
        var sshDaemonIntent = new Intent(this, SshDaemon.class);
        stopService(sshDaemonIntent);
    }
}
