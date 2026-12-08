package org.ftcagentkit.tracer;

import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.qualcomm.robotcore.hardware.Gamepad;

/**
 * Reads both gamepads of the running OpMode on the writer thread and records a field only when
 * it differs from the last sample. Presses shorter than one sample period can be missed.
 */
final class GamepadSampler {
    static final String[] FIELDS = {
        "left_stick_x", "left_stick_y", "right_stick_x", "right_stick_y",
        "left_trigger", "right_trigger",
        "dpad_up", "dpad_down", "dpad_left", "dpad_right",
        "a", "b", "x", "y",
        "left_bumper", "right_bumper", "left_stick_button", "right_stick_button",
        "back", "start", "guide", "touchpad",
    };
    private static final int ANALOG_FIELDS = 6;

    private final OpMode opMode;
    private final Recorder recorder;
    private final int[][] ids = new int[2][FIELDS.length];
    private final float[][] last = new float[2][FIELDS.length];
    private final float[] now = new float[FIELDS.length];
    private final boolean[] seen = new boolean[2];

    GamepadSampler(OpMode opMode, Recorder recorder) {
        this.opMode = opMode;
        this.recorder = recorder;
        for (int pad = 0; pad < 2; pad++) {
            for (int f = 0; f < FIELDS.length; f++) {
                ids[pad][f] = recorder.fixedName("pad" + (pad + 1) + ":" + FIELDS[f]);
            }
        }
    }

    void sample() {
        sample(0, opMode.gamepad1);
        sample(1, opMode.gamepad2);
    }

    private void sample(int pad, Gamepad g) {
        if (g == null) return;
        read(g, now);
        float[] previous = last[pad];
        boolean first = !seen[pad];
        for (int f = 0; f < FIELDS.length; f++) {
            float v = now[f];
            if (!first && Float.floatToIntBits(v) == Float.floatToIntBits(previous[f])) continue;
            previous[f] = v;
            if (f < ANALOG_FIELDS) {
                recorder.num(ids[pad][f], v);
            } else {
                recorder.bool(ids[pad][f], v != 0);
            }
        }
        seen[pad] = true;
    }

    private static void read(Gamepad g, float[] out) {
        out[0] = g.left_stick_x;
        out[1] = g.left_stick_y;
        out[2] = g.right_stick_x;
        out[3] = g.right_stick_y;
        out[4] = g.left_trigger;
        out[5] = g.right_trigger;
        out[6] = g.dpad_up ? 1 : 0;
        out[7] = g.dpad_down ? 1 : 0;
        out[8] = g.dpad_left ? 1 : 0;
        out[9] = g.dpad_right ? 1 : 0;
        out[10] = g.a ? 1 : 0;
        out[11] = g.b ? 1 : 0;
        out[12] = g.x ? 1 : 0;
        out[13] = g.y ? 1 : 0;
        out[14] = g.left_bumper ? 1 : 0;
        out[15] = g.right_bumper ? 1 : 0;
        out[16] = g.left_stick_button ? 1 : 0;
        out[17] = g.right_stick_button ? 1 : 0;
        out[18] = g.back ? 1 : 0;
        out[19] = g.start ? 1 : 0;
        out[20] = g.guide ? 1 : 0;
        out[21] = g.touchpad ? 1 : 0;
    }
}
