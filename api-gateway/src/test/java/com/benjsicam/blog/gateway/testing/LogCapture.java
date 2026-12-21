package com.benjsicam.blog.gateway.testing;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.LoggerFactory;
import org.slf4j.event.KeyValuePair;

/** The log events of a class, from INFO up, while it is open. */
public final class LogCapture implements AutoCloseable {

    /**
     * A log event: its level, message, key-value pairs and the exception logged with it, if any.
     */
    public record Entry(
            Level level, String message, Map<String, Object> keyValues, Throwable cause) {}

    private final Logger logger;
    private final Level previousLevel;
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    private LogCapture(Class<?> source) {
        logger = (Logger) LoggerFactory.getLogger(source);
        previousLevel = logger.getLevel();
        logger.setLevel(Level.INFO);
        appender.start();
        logger.addAppender(appender);
    }

    public static LogCapture of(Class<?> source) {
        return new LogCapture(source);
    }

    public List<Entry> entries() {
        return appender.list.stream().map(LogCapture::entry).toList();
    }

    /** The entries with a message. */
    public List<Entry> entries(String message) {
        return entries().stream().filter(entry -> entry.message().equals(message)).toList();
    }

    private static Entry entry(ILoggingEvent event) {
        Map<String, Object> keyValues = new LinkedHashMap<>();
        List<KeyValuePair> pairs = event.getKeyValuePairs();
        if (pairs != null) {
            pairs.forEach(pair -> keyValues.put(pair.key, pair.value));
        }
        Throwable cause =
                event.getThrowableProxy() instanceof ch.qos.logback.classic.spi.ThrowableProxy proxy
                        ? proxy.getThrowable()
                        : null;
        return new Entry(event.getLevel(), event.getFormattedMessage(), keyValues, cause);
    }

    @Override
    public void close() {
        logger.detachAppender(appender);
        logger.setLevel(previousLevel);
    }
}
