package xyz.ersi.immersivepanoramas.client;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import xyz.ersi.immersivepanoramas.platform.Services;

public final class ModLogger {
    static final Logger LOGGER = LoggerFactory.getLogger("ImmersivePanoramas");
    private static final boolean IS_DEV = Services.PLATFORM.isDevelopmentEnvironment();

    private ModLogger() {}

    public static void info(String message) {
        if (IS_DEV) {
            LOGGER.info(message);
        }
    }

    public static void info(String message, Object arg) {
        if (IS_DEV) {
            LOGGER.info(message, arg);
        }
    }

    public static void info(String message, Object arg1, Object arg2) {
        if (IS_DEV) {
            LOGGER.info(message, arg1, arg2);
        }
    }

    public static void warn(String message) {
        LOGGER.warn(message);
    }

    public static void warn(String message, Throwable t) {
        LOGGER.warn(message, t);
    }

    public static void warn(String message, Object arg) {
        LOGGER.warn(message, arg);
    }

    public static void warn(String message, Object arg1, Object arg2) {
        LOGGER.warn(message, arg1, arg2);
    }

    public static void error(String message, Throwable t) {
        LOGGER.error(message, t);
    }

    public static void error(String message, Object arg) {
        LOGGER.error(message, arg);
    }

    public static void error(String message, Object arg1, Object arg2) {
        LOGGER.error(message, arg1, arg2);
    }
}
