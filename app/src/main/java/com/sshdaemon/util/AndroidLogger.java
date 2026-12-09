package com.sshdaemon.util;

import com.sshdaemon.BuildConfig;

import org.apache.log4j.BasicConfigurator;
import org.apache.log4j.Level;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class AndroidLogger {

    static {
        // Configure log4j (reload4j) exactly once. BasicConfigurator.configure() adds a
        // new ConsoleAppender on every call, and its default root level is DEBUG, so
        // calling it per getLogger() duplicated every line and routed all of MINA SSHD's
        // per-packet/per-SFTP-request debug output through System.out into logcat.
        // On real devices logcat writes are slow and rate-limited, which stalled the
        // SSH I/O threads and throttled transfers.
        BasicConfigurator.configure();
        org.apache.log4j.Logger.getRootLogger().setLevel(Level.INFO);
        org.apache.log4j.Logger.getLogger("org.apache.sshd")
                .setLevel(BuildConfig.DEBUG ? Level.INFO : Level.WARN);
    }

    private static final Logger logger = LoggerFactory.getLogger(AndroidLogger.class);

    public static Logger getLogger() {
        return logger;
    }
}
