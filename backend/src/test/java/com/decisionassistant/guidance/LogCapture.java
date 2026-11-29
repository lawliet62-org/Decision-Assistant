package com.decisionassistant.guidance;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.util.List;

/** 가격 검증기의 거절 단계 로그를 원문 없이 확인하기 위한 테스트 도구. */
final class LogCapture implements AutoCloseable {
    private final Logger logger;
    private final ListAppender<ILoggingEvent> events = new ListAppender<>();

    LogCapture(Class<?> type) {
        logger = (Logger) org.slf4j.LoggerFactory.getLogger(type);
        events.start();
        logger.addAppender(events);
    }
    List<String> messages() { return events.list.stream().map(ILoggingEvent::getFormattedMessage).toList(); }
    void clear() { events.list.clear(); }
    @Override public void close() { logger.detachAppender(events); events.stop(); }
}
