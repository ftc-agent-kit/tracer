package org.ftcagentkit.tracer;

import com.qualcomm.robotcore.eventloop.opmode.OpMode;

import org.firstinspires.ftc.robotcore.external.Func;
import org.firstinspires.ftc.robotcore.external.Telemetry;
import org.firstinspires.ftc.robotcore.internal.opmode.TelemetryInternal;

/**
 * Sits in {@code opMode.telemetry} during a traced run and passes every call to the SDK's
 * telemetry. It records each {@code addData} value under its caption when the call is made, and
 * each {@code update()} as a loop signal. It implements {@link TelemetryInternal} because the SDK
 * resets and flushes telemetry through that interface only when {@code telemetry} implements it.
 * A team that wraps it, for example in a {@code MultipleTelemetry}, still reaches it.
 */
final class TracingTelemetry implements Telemetry, TelemetryInternal {
    final Telemetry inner;
    private final Recorder rec;
    private final LoopClock loop;
    private final OpMode timedOpMode;
    private int linePosition;

    /** {@code timedOpMode} is null for a LinearOpMode, whose {@code time} field is not per loop. */
    TracingTelemetry(Telemetry inner, Recorder rec, LoopClock loop, OpMode timedOpMode) {
        this.inner = inner;
        this.rec = rec;
        this.loop = loop;
        this.timedOpMode = timedOpMode;
    }

    @Override public Item addData(String caption, String format, Object... args) {
        Item item = inner.addData(caption, format, args);
        rec.telemetryFormat(caption, format, args);
        return item;
    }

    @Override public Item addData(String caption, Object value) {
        Item item = inner.addData(caption, value);
        rec.telemetry(caption, value);
        return item;
    }

    @Override public <T> Item addData(String caption, Func<T> valueProducer) {
        return inner.addData(caption, valueProducer);
    }

    @Override public <T> Item addData(String caption, String format, Func<T> valueProducer) {
        return inner.addData(caption, format, valueProducer);
    }

    @Override public boolean removeItem(Item item) {
        return inner.removeItem(item);
    }

    @Override public void clear() {
        inner.clear();
        linePosition = 0;
    }

    @Override public void clearAll() {
        inner.clearAll();
        linePosition = 0;
    }

    @Override public Object addAction(Runnable action) {
        return inner.addAction(action);
    }

    @Override public boolean removeAction(Object token) {
        return inner.removeAction(token);
    }

    @Override public void speak(String text) {
        inner.speak(text);
    }

    @Override public void speak(String text, String languageCode, String countryCode) {
        inner.speak(text, languageCode, countryCode);
    }

    @Override public boolean update() {
        boolean sent = inner.update();
        linePosition = 0;
        OpMode m = timedOpMode;
        if (m != null) {
            try {
                loop.onTelemetryUpdate(m.time);
            } catch (Throwable t) {
                rec.fault(t);
            }
        }
        return sent;
    }

    @Override public Line addLine() {
        Line line = inner.addLine();
        linePosition++;
        return line;
    }

    @Override public Line addLine(String lineCaption) {
        Line line = inner.addLine(lineCaption);
        rec.telemetryLine(++linePosition, lineCaption);
        return line;
    }

    @Override public boolean removeLine(Line line) {
        return inner.removeLine(line);
    }

    @Override public boolean isAutoClear() {
        return inner.isAutoClear();
    }

    @Override public void setAutoClear(boolean autoClear) {
        inner.setAutoClear(autoClear);
    }

    @Override public int getMsTransmissionInterval() {
        return inner.getMsTransmissionInterval();
    }

    @Override public void setMsTransmissionInterval(int msTransmissionInterval) {
        inner.setMsTransmissionInterval(msTransmissionInterval);
    }

    @Override public String getItemSeparator() {
        return inner.getItemSeparator();
    }

    @Override public void setItemSeparator(String itemSeparator) {
        inner.setItemSeparator(itemSeparator);
    }

    @Override public String getCaptionValueSeparator() {
        return inner.getCaptionValueSeparator();
    }

    @Override public void setCaptionValueSeparator(String captionValueSeparator) {
        inner.setCaptionValueSeparator(captionValueSeparator);
    }

    @Override public void setDisplayFormat(DisplayFormat displayFormat) {
        inner.setDisplayFormat(displayFormat);
    }

    @Override public void setNumDecimalPlaces(int minDecimalPlaces, int maxDecimalPlaces) {
        inner.setNumDecimalPlaces(minDecimalPlaces, maxDecimalPlaces);
    }

    @Override public Log log() {
        return inner.log();
    }

    @Override public boolean tryUpdateIfDirty() {
        return inner instanceof TelemetryInternal && ((TelemetryInternal) inner).tryUpdateIfDirty();
    }

    @Override public void resetTelemetryForOpMode() {
        if (inner instanceof TelemetryInternal) ((TelemetryInternal) inner).resetTelemetryForOpMode();
        linePosition = 0;
    }
}
