package com.sshdaemon.sshd;

import static android.app.PendingIntent.FLAG_IMMUTABLE;
import static com.sshdaemon.sshd.SshFingerprint.fingerprintMD5;
import static com.sshdaemon.sshd.SshFingerprint.fingerprintSHA256;
import static com.sshdaemon.util.AndroidLogger.getLogger;
import static com.sshdaemon.util.ExternalStorage.createDirIfNotExists;
import static com.sshdaemon.util.ExternalStorage.getRootPath;
import static org.apache.sshd.common.cipher.BuiltinCiphers.aes128ctr;
import static org.apache.sshd.common.cipher.BuiltinCiphers.aes128gcm;
import static org.apache.sshd.common.cipher.BuiltinCiphers.aes192ctr;
import static org.apache.sshd.common.cipher.BuiltinCiphers.aes256ctr;
import static org.apache.sshd.common.cipher.BuiltinCiphers.aes256gcm;
import static org.bouncycastle.jce.provider.BouncyCastleProvider.PROVIDER_NAME;
import static java.lang.Math.max;
import static java.util.Objects.isNull;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.wifi.WifiManager;
import android.os.IBinder;
import android.os.PowerManager;
import android.service.quicksettings.TileService;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.sshdaemon.MainActivity;
import com.sshdaemon.R;

import org.apache.sshd.common.file.virtualfs.VirtualFileSystemFactory;
import org.apache.sshd.common.util.security.SecurityUtils;
import org.apache.sshd.common.util.threads.ThreadUtils;
import org.apache.sshd.contrib.server.subsystem.sftp.SimpleAccessControlSftpEventListener;
import org.apache.sshd.core.CoreModuleProperties;
import org.apache.sshd.server.ServerBuilder;
import org.apache.sshd.server.SshServer;
import org.apache.sshd.server.keyprovider.SimpleGeneratorHostKeyProvider;
import org.apache.sshd.sftp.SftpModuleProperties;
import org.apache.sshd.sftp.server.SftpSubsystemFactory;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.slf4j.Logger;

import java.io.File;
import java.io.IOException;
import java.nio.file.Paths;
import java.security.Security;
import java.security.interfaces.ECPublicKey;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class SshDaemon extends Service {

    public static final String ACTION_SERVICE_STATE_CHANGED = "com.daemon.ssh.SERVICE_STATE_CHANGED";
    public static final int NOTIFICATION_ID = 1;
    private static final int TIMEOUT_NOTIFICATION_ID = 2;
    public static final String AUTHORIZED_KEY_PATH = "SshDaemon/authorized_keys";
    public static final String CHANNEL_ID = "SshDaemonServiceChannel";
    public static final String SSH_DAEMON = "SshDaemon";
    // Preferences file written by MainActivity.getPreferences(MODE_PRIVATE), which
    // resolves to the file named after the activity's class. All service configuration
    // is read back from here so the intent is only a start trigger.
    public static final String PREFS_NAME = "com.sshdaemon.MainActivity";
    private static final Logger logger = getLogger();
    private static final int THREAD_POOL_SIZE = 10;
    private static final int DEFAULT_PORT = 8022;

    private static volatile boolean isServiceRunning = false;

    // Transport tuning. Wi-Fi has a high and jittery RTT, so a larger channel window
    // keeps more data in flight per round trip. Socket buffers are deliberately NOT
    // set: setting SO_RCVBUF/SO_SNDBUF disables the kernel's TCP buffer autotuning.
    private static final long CHANNEL_WINDOW_SIZE = 8L * 1024 * 1024;
    private static final int NIO2_READ_BUFFER_SIZE = 64 * 1024;
    private static final int SFTP_MAX_DATA_PACKET_LENGTH = 256 * 1024;
    private static final String CONSCRYPT_PROVIDER_NAME = "AndroidOpenSSL";

    static {
        // Bulk crypto (Cipher/Mac) must NOT come from BouncyCastle: BC is pure Java and
        // cannot use the ARMv8 AES/SHA instructions, so every transfer becomes CPU-bound
        // and real devices thermally throttle. With these set to "none" MINA SSHD's BC
        // registrar declines those entity types and falls back to the platform default
        // provider (Conscrypt/BoringSSL on Android, hardware-accelerated). BC is still
        // used for key parsing/generation and signatures.
        System.setProperty("org.apache.sshd.security.provider.BC.Cipher", "none");
        System.setProperty("org.apache.sshd.security.provider.BC.Mac", "none");
        // The "none" properties alone are not enough on Android: when no registrar claims
        // an entity, MINA falls back to its default provider, and SecurityUtils.register()
        // sets that default to BC whenever BC is registered. Pin it to Conscrypt so the
        // Cipher/Mac fallback really reaches the native provider.
        if (Security.getProvider(CONSCRYPT_PROVIDER_NAME) != null) {
            System.setProperty("org.apache.sshd.security.defaultProvider", CONSCRYPT_PROVIDER_NAME);
        }

        Security.removeProvider(PROVIDER_NAME);
        if (SecurityUtils.isRegistrationCompleted()) {
            logger.info("Security provider registration is already completed");
        } else {
            try {
                Security.addProvider(new BouncyCastleProvider());
                logger.info("Set security provider to:{}, registration completed:{}", PROVIDER_NAME, SecurityUtils.isRegistrationCompleted());
            } catch (Exception e) {
                logger.error("Exception while registering security provider: ", e);
            }
        }
    }

    private SshServer sshd;
    private PowerManager.WakeLock wakeLock;
    private WifiManager.WifiLock wifiLock;

    public SshDaemon() {
        // Default constructor required for Service
    }

    public SshDaemon(String selectedInterface, int port, String user, String password, String sftpRootPath,
                     boolean passwordAuthEnabled, boolean readOnly) {
        init(selectedInterface, port, user, password, sftpRootPath, passwordAuthEnabled, readOnly);
    }

    public static boolean publicKeyAuthenticationExists() {
        var authorizedKeyPath = getRootPath() + AUTHORIZED_KEY_PATH;
        var authorizedKeyFile = new File(authorizedKeyPath);
        if (!authorizedKeyFile.exists()) {
            return false;
        }
        var authenticator = new SshPublicKeyAuthenticator();
        return authenticator.loadKeysFromPath(authorizedKeyPath);
    }

    public static boolean isRunning() {
        return isServiceRunning;
    }

    public static Map<SshFingerprint.DIGESTS, String> getFingerPrints() {
        var result = new HashMap<SshFingerprint.DIGESTS, String>();
        try {
            var rootPath = getRootPath();
            var keyProvider =
                    new SimpleGeneratorHostKeyProvider(Paths.get(rootPath + SSH_DAEMON + "/ssh_host_rsa_key"));
            var keyPairs = keyProvider.loadKeys(null);
            if (!keyPairs.isEmpty()) {
                ECPublicKey publicKey = (ECPublicKey) keyPairs.get(0).getPublic();
                result.put(SshFingerprint.DIGESTS.MD5, fingerprintMD5(publicKey));
                result.put(SshFingerprint.DIGESTS.SHA256, fingerprintSHA256(publicKey));
            } else {
                logger.warn("No host key pairs available");
            }
        } catch (Exception e) {
            logger.error("Failed to get fingerprints", e);
        }
        return result;
    }

    private void init(String selectedInterface, int port, String user, String password, String sftpRootPath,
                      boolean passwordAuthEnabled, boolean readOnly) {

        if (port < 1024 || port > 65535) {
            throw new IllegalArgumentException("Port must be between 1024 and 65535");
        }
        var sftpRoot = new File(sftpRootPath);
        if (!sftpRoot.exists() || !sftpRoot.canWrite()) {
            throw new IllegalArgumentException("SFTP root path does not exist or is not writable");
        }

        var rootPath = getRootPath();
        var path = rootPath + SSH_DAEMON;
        createDirIfNotExists(path);
        System.setProperty("user.home", sftpRootPath);

        this.sshd = ServerBuilder
                .builder()
                .cipherFactories(List.of(aes128ctr, aes192ctr, aes256ctr, aes128gcm, aes256gcm))
                .build();

        if (!isNull(selectedInterface)) {
            sshd.setHost(selectedInterface);
        }

        sshd.setPort(port);

        CoreModuleProperties.WINDOW_SIZE.set(sshd, CHANNEL_WINDOW_SIZE);
        CoreModuleProperties.NIO2_READ_BUFFER_SIZE.set(sshd, NIO2_READ_BUFFER_SIZE);
        SftpModuleProperties.MAX_READDATA_PACKET_LENGTH.set(sshd, SFTP_MAX_DATA_PACKET_LENGTH);
        SftpModuleProperties.MAX_WRITEDATA_PACKET_LENGTH.set(sshd, SFTP_MAX_DATA_PACKET_LENGTH);

        var authorizedKeyPath = rootPath + AUTHORIZED_KEY_PATH;
        var authorizedKeyFile = new File(authorizedKeyPath);
        if (authorizedKeyFile.exists()) {
            final var authenticator = new SshPublicKeyAuthenticator();
            if (authenticator.loadKeysFromPath(authorizedKeyPath)) {
                sshd.setPublickeyAuthenticator(authenticator);
            } else {
                logger.warn("Failed to load authorized keys from {}", authorizedKeyPath);
            }
        }

        if (passwordAuthEnabled || !authorizedKeyFile.exists()) {
            sshd.setPasswordAuthenticator(new SshPasswordAuthenticator(user, password));
        }

        // Explicitly disable other authentication methods to ensure security
        sshd.setKeyboardInteractiveAuthenticator(null);
        sshd.setGSSAuthenticator(null);
        sshd.setHostBasedAuthenticator(null);

        // Ensure authentication is required - no anonymous access
        if (!authorizedKeyFile.exists() && !passwordAuthEnabled) {
            throw new IllegalStateException("No authentication method is enabled. Either enable password authentication or provide authorized keys.");
        }

        // Log authentication configuration for debugging
        logger.info("Authentication configuration:");
        logger.info("  - Public key auth: {}", authorizedKeyFile.exists());
        logger.info("  - Password auth: {}", passwordAuthEnabled || !authorizedKeyFile.exists());
        logger.info("  - User: {}", user);

        var keyProvider =
                new SimpleGeneratorHostKeyProvider(Paths.get(path + "/ssh_host_rsa_key"));
        sshd.setKeyPairProvider(keyProvider);

        // Always use native shell - this is the only supported shell
        logger.info("Using native system shell");
        sshd.setShellFactory(new NativeShellFactory(sftpRootPath));

        // Add command factory to support rsync and other command execution
        sshd.setCommandFactory(new NativeCommandFactory(sftpRootPath));

        int threadPools = max(THREAD_POOL_SIZE, Runtime.getRuntime().availableProcessors() * 2);
        logger.info("Thread pool size: {}", threadPools);
        SftpSubsystemFactory factory = new SftpSubsystemFactory.Builder()
                .withExecutorServiceProvider(() ->
                        ThreadUtils.newFixedThreadPool("SFTP-Subsystem", threadPools))
                .build();
        if (readOnly) {
            factory.addSftpEventListener(SimpleAccessControlSftpEventListener.READ_ONLY_ACCESSOR);
        }
        sshd.setSubsystemFactories(Collections.singletonList(factory));
        sshd.setFileSystemFactory(new VirtualFileSystemFactory(Paths.get(sftpRootPath)));
    }

    private Notification createNotification(String contentText, PendingIntent pendingIntent) {
        return new NotificationCompat.Builder(getApplicationContext(), CHANNEL_ID)
                .setContentTitle(SSH_DAEMON)
                .setContentText(contentText)
                .setSmallIcon(R.drawable.play_arrow_fill0_wght400_grad0_opsz48)
                .setOngoing(true)
                .setContentIntent(pendingIntent)
                .build();
    }

    @Override
    public int onStartCommand(@Nullable Intent intent, int flags, int startId) {

        // The intent is only a trigger; all configuration is read from the
        // persisted preferences below. When the OS recreates a START_STICKY
        // service after the process was killed it re-delivers a null intent,
        // which is why we must not rely on any intent extras here.

        var notificationIntent = new Intent(getApplicationContext(), MainActivity.class);
        var pendingIntent = PendingIntent.getActivity(getApplicationContext(),
                0, notificationIntent, FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        try {
            var serviceChannel = new NotificationChannel(
                    CHANNEL_ID,
                    CHANNEL_ID,
                    NotificationManager.IMPORTANCE_HIGH
            );

            var manager = getSystemService(NotificationManager.class);
            manager.createNotificationChannel(serviceChannel);

            var notification = createNotification(SSH_DAEMON, pendingIntent);
            startForeground(NOTIFICATION_ID, notification);

            var config = loadConfigFromPrefs();
            init(config.selectedInterface(), config.port(), config.user(), config.password(),
                    config.sftpRootPath(), config.passwordAuthEnabled(), config.readOnly());
            sshd.start();
            isServiceRunning = true;
            sendBroadcast(new Intent(ACTION_SERVICE_STATE_CHANGED).setPackage(getPackageName()));
            TileService.requestListeningState(this, new ComponentName(this, SshDaemonTileService.class));
            acquireLocks();
            logger.info("SSH daemon started on port {}", config.port());
            updateNotification("SSH Server Running on port " + config.port(), pendingIntent);
        } catch (IOException e) {
            logger.error("Failed to start SSH daemon", e);
            updateNotification("Failed to start SSH Server: " + e.getMessage(), pendingIntent);
            stopSelf();
        } catch (IllegalArgumentException | IllegalStateException e) {
            logger.error("Invalid configuration", e);
            updateNotification("Invalid configuration: " + e.getMessage(), pendingIntent);
            stopSelf();
        }
        return START_STICKY;
    }

    private SshConfig loadConfigFromPrefs() {
        var prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE);

        var selectedInterface = prefs.getString(getString(R.string.select_network_interface), null);
        var portStr = prefs.getString(getString(R.string.default_port_value),
                getString(R.string.default_port_value));
        var user = prefs.getString(getString(R.string.default_user_value),
                getString(R.string.default_user_value));
        var password = prefs.getString(getString(R.string.default_password_value), "");
        var sftpRootPath = prefs.getString(getString(R.string.sftp_root_path), "/");
        var passwordAuthEnabled = prefs.getBoolean(getString(R.string.password_authentication_enabled), true);
        var readOnly = prefs.getBoolean(getString(R.string.read_only), false);

        int port;
        try {
            port = Integer.parseInt(portStr);
        } catch (NumberFormatException e) {
            port = DEFAULT_PORT;
        }

        return new SshConfig(selectedInterface, port, user, password, sftpRootPath,
                passwordAuthEnabled, readOnly);
    }

    private record SshConfig(String selectedInterface, int port, String user, String password,
                             String sftpRootPath, boolean passwordAuthEnabled, boolean readOnly) {
    }

    private void updateNotification(String status, PendingIntent pendingIntent) {
        Notification notification = createNotification(status, pendingIntent);
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.notify(NOTIFICATION_ID, notification);
    }

    private void acquireLocks() {
        PowerManager powerManager = (PowerManager) getSystemService(Context.POWER_SERVICE);
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SshDaemon:WakeLock");
        if (!isNull(wakeLock)) {
            wakeLock.acquire(Long.MAX_VALUE);
        }

        // Use HIGH_PERF rather than LOW_LATENCY: for an SSH/SFTP server throughput
        // matters more than latency, and LOW_LATENCY caps aggregation/rate on some
        // Wi-Fi chipsets (e.g. Pixel 10), degrading transfer performance.
        WifiManager wifiManager = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (!isNull(wifiManager)) {
            wifiLock = wifiManager.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "SshDaemon:WifiLock");
        }
        if (!isNull(wifiLock)) {
            wifiLock.acquire();
        }
    }

    private void releaseLocks() {
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
        if (wifiLock != null && wifiLock.isHeld()) {
            wifiLock.release();
        }
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        isServiceRunning = false;
        releaseLocks();
        sendBroadcast(new Intent(ACTION_SERVICE_STATE_CHANGED).setPackage(getPackageName()));
        TileService.requestListeningState(this, new ComponentName(this, SshDaemonTileService.class));
        try {
            if (sshd != null && sshd.isStarted()) {
                sshd.stop();
                logger.info("SSH daemon stopped");
            }
        } catch (IOException e) {
            logger.error("Failed to stop SSH daemon", e);
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.cancel(NOTIFICATION_ID);
    }

    /**
     * Android 15+ limits dataSync foreground services to 6 hours per 24h. When the
     * limit is hit the system calls this and expects stopSelf() within seconds,
     * otherwise the app is crashed/ANR'd. Stop cleanly and tell the user why.
     */
    @Override
    public void onTimeout(int startId, int fgsType) {
        logger.warn("Foreground service time limit reached (type {}), stopping SSH daemon", fgsType);
        var pendingIntent = PendingIntent.getActivity(getApplicationContext(), 0,
                new Intent(getApplicationContext(), MainActivity.class),
                FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        var notification = new NotificationCompat.Builder(getApplicationContext(), CHANNEL_ID)
                .setContentTitle(SSH_DAEMON)
                .setContentText(getString(R.string.service_time_limit_reached))
                .setSmallIcon(R.drawable.play_arrow_fill0_wght400_grad0_opsz48)
                .setAutoCancel(true)
                .setContentIntent(pendingIntent)
                .build();
        getSystemService(NotificationManager.class).notify(TIMEOUT_NOTIFICATION_ID, notification);
        stopSelf();
    }

    @Override
    public void onTaskRemoved(Intent rootIntent) {
        super.onTaskRemoved(rootIntent);
        stopForeground(STOP_FOREGROUND_REMOVE);
        NotificationManager manager = getSystemService(NotificationManager.class);
        manager.cancel(NOTIFICATION_ID);
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
