package com.bankflow.ui;

import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.AppenderBase;

import javax.swing.*;

/**
 * 自定义 Logback Appender，将日志输出到 Swing JTextArea。
 * 替代原来通过 System.setOut 重定向的方式，避免全局副作用和资源泄漏。
 */
public class TextAreaLogAppender extends AppenderBase<ILoggingEvent> {

    private static volatile JTextArea textArea;

    @Override
    protected void append(ILoggingEvent event) {
        JTextArea area = textArea;
        if (area == null) {
            return;
        }
        String message = event.getFormattedMessage();
        SwingUtilities.invokeLater(() -> {
            JTextArea current = textArea;
            if (current != null) {
                current.append(message);
                if (!message.endsWith("\n")) {
                    current.append("\n");
                }
                current.setCaretPosition(current.getDocument().getLength());
            }
        });
    }

    /**
     * 设置目标 JTextArea（全局静态设置，因为 Logback Appender 通过 XML 实例化无法传参）。
     */
    public static void setTextArea(JTextArea area) {
        textArea = area;
    }

    /**
     * 清除 JTextArea 引用（窗口关闭时调用，防止内存泄漏）。
     */
    public static void clearTextArea() {
        textArea = null;
    }
}
