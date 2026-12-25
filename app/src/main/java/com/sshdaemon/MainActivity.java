package com.sshdaemon;

import static com.sshdaemon.sshd.SshDaemon.ACTION_SERVICE_STATE_CHANGED;
import static com.sshdaemon.sshd.SshDaemon.AUTHORIZED_KEY_PATH;
import static com.sshdaemon.sshd.SshDaemon.NOTIFICATION_ID;
import static com.sshdaemon.sshd.SshDaemon.getFingerPrints;
import static com.sshdaemon.sshd.SshDaemon.publicKeyAuthenticationExists;
import static com.sshdaemon.sshd.SshPassword.getRandomString;
import static com.sshdaemon.util.ExternalStorage.getAllStorageLocations;
import static com.sshdaemon.util.ExternalStorage.getRootPath;
import static com.sshdaemon.util.ExternalStorage.hasMultipleStorageLocations;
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
import android.content.res.ColorStateList;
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

import androidx.activity.EdgeToEdge;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.widget.TextViewCompat;

import com.google.android.material.color.MaterialColors;
import com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.sshdaemon.net.NetworkChangeReceiver;
import com.sshdaemon.sshd.SshDaemon;
import com.sshdaemon.sshd.SshFingerprint;
import com.sshdaemon.sshd.SshPublicKeyAuthenticator;
import com.sshdaemon.util.AppSettings;
import com.sshdaemon.util.PasswordStore;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

public class MainActivity extends AppCompatActivity {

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
        final View sftpPathsContainer;
        final View generate;
        final MaterialSwitch passwordAuthenticationEnabled;
        final MaterialSwitch readonly;
        final MaterialSwitch keepScreenOn;
        final MaterialSwitch startOnLaunch;
        final ImageView keyBasedAuthentication;
        final TextView keyStatusText;
        final ExtendedFloatingActionButton startStopAction;
        final TextView serverStatusTitle;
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
            sftpPathsContainer = activity.findViewById(R.id.sftp_paths_container);
            generate = activity.findViewById(R.id.generate);
            passwordAuthenticationEnabled = activity.findViewById(R.id.password_authentication_enabled);
            readonly = activity.findViewById(R.id.readonly_switch);
            keepScreenOn = activity.findViewById(R.id.keep_screen_on_switch);
            startOnLaunch = activity.findViewById(R.id.start_on_launch_switch);
            keyBasedAuthentication = activity.findViewById(R.id.key_based_authentication);
            keyStatusText = activity.findViewById(R.id.key_status_text);
            startStopAction = activity.findViewById(R.id.start_stop_action);
            serverStatusTitle = activity.findViewById(R.id.server_status_title);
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
        views.generate.setEnabled(enable);
        views.readonly.setEnabled(enable);
        views.keepScreenOn.setEnabled(enable);
        views.startOnLaunch.setEnabled(enable);
    }

    private void configureSpinnerVisibility() {
        int visibility = hasMultipleStorageLocations(this) ? View.VISIBLE : View.GONE;
        views.sftpPathsContainer.setVisibility(visibility);
        createSpinnerAdapter(views.sftpPaths);
    }

    private void configureAuthenticationViews(boolean enable) {
        boolean hasPublicKey = publicKeyAuthenticationExists();
        int keyIcon = hasPublicKey ? R.drawable.key_black_24dp : R.drawable.key_off_black_24dp;
        views.keyBasedAuthentication.setImageResource(keyIcon);
        int keyCount = hasPublicKey ? authorizedKeyCount() : 0;
        views.keyStatusText.setText(keyCount > 0
                ? getResources().getQuantityString(R.plurals.key_status_loaded, keyCount, keyCount)
                : getString(R.string.key_status_none));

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
        views.startStopAction.setText(enable ? R.string.start_server : R.string.stop_server);
        views.startStopAction.setIconResource(enable ? R.drawable.ic_play_24 : R.drawable.ic_stop_24);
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
        boolean running = !enable;
        views.serverStatusTitle.setText(running ? R.string.server_status_running : R.string.server_status_stopped);
        int dotColor = running ? androidx.appcompat.R.attr.colorPrimary : com.google.android.material.R.attr.colorOutline;
        TextViewCompat.setCompoundDrawableTintList(views.serverStatusTitle,
                ColorStateList.valueOf(MaterialColors.getColor(views.serverStatusTitle, dotColor)));

        var addresses = getListeningAddresses();
        if (running && !addresses.isEmpty()) {
            views.serverStatusSummary.setText(getString(R.string.listening_on, String.join(", ", addresses)));
        } else {
            views.serverStatusSummary.setText(R.string.status_stopped_hint);
        }
        views.serverStatusSummary.setVisibility(running && addresses.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private List<String> getListeningAddresses() {
        if (selectedInterface != null) {
            return List.of(selectedInterface);
        }
        var adapter = (ArrayAdapter<String>) views.networkInterfaceSpinner.getAdapter();
        List<String> addresses = new ArrayList<>();
        if (adapter != null) {
            // Skip the first item which is "all interfaces"
            for (int i = 1; i < adapter.getCount(); i++) {
                addresses.add(adapter.getItem(i));
            }
        }
        return addresses;
    }

    // Fingerprint Management
    private void setFingerPrints(Map<SshFingerprint.DIGESTS, String> fingerPrints) {
        views.serverFingerprints.removeAllViews();
        for (var digest : new SshFingerprint.DIGESTS[]{SshFingerprint.DIGESTS.SHA256, SshFingerprint.DIGESTS.MD5}) {
            var value = fingerPrints.get(digest);
            if (value == null) {
                continue;
            }
            var label = new TextView(this);
            label.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelMedium);
            label.setTextColor(MaterialColors.getColor(label, com.google.android.material.R.attr.colorOnSurfaceVariant));
            label.setText(digest.name());
            if (views.serverFingerprints.getChildCount() > 0) {
                label.setPadding(0, getResources().getDimensionPixelSize(R.dimen.fingerprint_spacing), 0, 0);
            }
            var text = new TextView(this);
            text.setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall);
            text.setTypeface(android.graphics.Typeface.MONOSPACE);
            text.setText(value);
            views.serverFingerprints.addView(label);
            views.serverFingerprints.addView(text);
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
        var editor = AppSettings.prefs(this).edit();

        editor.putString(AppSettings.KEY_NETWORK_INTERFACE, selectedInterface);
        editor.putString(AppSettings.KEY_PORT, port);
        editor.putString(AppSettings.KEY_USER, user);
        passwordStore.save(editor, password);
        editor.putString(AppSettings.KEY_SFTP_ROOT_PATH, sftpRootPath);
        editor.putBoolean(AppSettings.KEY_PASSWORD_AUTH_ENABLED, passwordAuthenticationEnabled);
        editor.putBoolean(AppSettings.KEY_READ_ONLY, readOnly);
        editor.putBoolean(AppSettings.KEY_KEEP_SCREEN_ON, views.keepScreenOn.isChecked());
        editor.putBoolean(AppSettings.KEY_START_ON_LAUNCH, views.startOnLaunch.isChecked());

        editor.apply();
    }

    private void restoreValues() {
        var preferences = AppSettings.prefs(this);

        restoreNetworkInterface(preferences);
        restoreTextFields(preferences);
        restoreSwitches(preferences);
        restoreSftpPath(preferences);
    }

    private void restoreNetworkInterface(android.content.SharedPreferences preferences) {
        setSelectedInterface(preferences.getString(AppSettings.KEY_NETWORK_INTERFACE, null));
        var adapter = (ArrayAdapter<String>) views.networkInterfaceSpinner.getAdapter();
        var position = adapter.getPosition(selectedInterface);

        if (position >= 0) {
            views.networkInterfaceSpinner.setSelection(position);
        }
    }

    private void restoreTextFields(android.content.SharedPreferences preferences) {
        var defaultPort = getString(R.string.default_port_value);
        var defaultUser = getString(R.string.default_user_value);

        views.portValue.setText(preferences.getString(AppSettings.KEY_PORT, defaultPort));
        views.userValue.setText(preferences.getString(AppSettings.KEY_USER, defaultUser));
        // Keep the generated password from initializeApp() only if none is stored yet.
        var password = passwordStore.load(preferences);
        if (password != null) {
            views.passwordValue.setText(password);
        }
    }

    private void restoreSwitches(android.content.SharedPreferences preferences) {
        views.passwordAuthenticationEnabled.setChecked(
                preferences.getBoolean(AppSettings.KEY_PASSWORD_AUTH_ENABLED, true)
        );
        views.readonly.setChecked(
                preferences.getBoolean(AppSettings.KEY_READ_ONLY, false)
        );
        views.keepScreenOn.setChecked(
                preferences.getBoolean(AppSettings.KEY_KEEP_SCREEN_ON, false)
        );
        views.startOnLaunch.setChecked(preferences.getBoolean(AppSettings.KEY_START_ON_LAUNCH, false));
    }

    private void restoreSftpPath(android.content.SharedPreferences preferences) {
        createSpinnerAdapter(views.sftpPaths);
        var savedPath = preferences.getString(AppSettings.KEY_SFTP_ROOT_PATH, "/");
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
        // Edge-to-edge with status/navigation bar icons that match light or dark mode.
        EdgeToEdge.enable(this);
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
            int keyCount = authorizedKeyCount();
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

    private int authorizedKeyCount() {
        var authenticator = new SshPublicKeyAuthenticator();
        return authenticator.loadKeysFromPath(getRootPath() + AUTHORIZED_KEY_PATH)
                ? authenticator.getAuthorizedKeys().size() : 0;
    }

    public void fingerprintsClicked(View view) {
        var sha256 = getFingerPrints().get(SshFingerprint.DIGESTS.SHA256);
        if (sha256 != null) {
            copyToClipboard(sha256, R.string.fingerprint_copied);
        }
    }

    private void copyToClipboard(String text, int toastMessage) {
        var clipboard = getSystemService(ClipboardManager.class);
        clipboard.setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), text));
        // Android 13+ shows its own confirmation for clipboard writes.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(this, toastMessage, Toast.LENGTH_SHORT).show();
        }
    }

    public void generateClicked(View view) {
        var passwordField = (TextInputEditText) views.passwordValue;
        passwordField.setText(getRandomString(6));
    }

    public void passwordSwitchClicked(View passwordAuthenticationEnabled) {
        var passwordSwitch = (MaterialSwitch) passwordAuthenticationEnabled;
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
        var preferences = AppSettings.prefs(this);
        var promptedKey = AppSettings.KEY_BATTERY_OPTIMIZATION_PROMPTED;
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
