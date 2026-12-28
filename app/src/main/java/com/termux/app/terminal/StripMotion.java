package com.termux.app.terminal;

/**
 * A critically damped spring, stepped from its current value and velocity. Retargeting it mid-flight
 * or handing it the speed of a finger keeps the motion continuous.
 */
final class StripMotion {
    /** The stiffness niri uses to move its view, for a unit mass. */
    private static final double OMEGA = Math.sqrt(800);
    /** Seconds of travel at the release speed that a fling adds before snapping. */
    private static final float PROJECTION = 0.3f;

    float value, velocity, target;

    void step(float seconds) {
        double offset = value - target;
        double b = velocity + OMEGA * offset;
        double decay = Math.exp(-OMEGA * seconds);
        value = (float) (target + (offset + b * seconds) * decay);
        velocity = (float) ((velocity - OMEGA * b * seconds) * decay);
        if (Math.abs(value - target) < 0.0005f && Math.abs(velocity) < 0.01f) jump();
    }

    void jump() {
        value = target;
        velocity = 0;
    }

    boolean atRest() {
        return value == target && velocity == 0;
    }

    /** Follow the finger at a third of its speed past either end. */
    static float rubberBand(float position, int count) {
        int last = Math.max(0, count - 1);
        if (position < 0) return position / 3;
        return position > last ? last + (position - last) / 3 : position;
    }

    /** @param lift Height above the strip as a fraction of the card, negative upwards. */
    static boolean closes(float lift, float velocity) {
        return lift + velocity * 0.1f < -0.35f;
    }

    /** @param start Limits the result to its neighbours, or -1 to let a fling cross several sessions. */
    static int snap(float position, float velocity, int start, int count) {
        int index = Math.round(position + velocity * PROJECTION);
        if (start >= 0) index = Math.max(start - 1, Math.min(start + 1, index));
        return Math.max(0, Math.min(count - 1, index));
    }
}
