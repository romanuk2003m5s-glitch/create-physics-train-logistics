package kreiat.dispatch.core;

/**
 * Motion from start to stop: speeding up, steady speed, braking.
 */
public record Motion(double top, double accel, double brake) {
    public static final Motion USUAL = new Motion(1.4, 0.003, 0.006);

    public double at(double x, double total) {
        x = Math.max(0, Math.min(x, total));
        double v = Math.min(top, Math.sqrt(2 * total * accel * brake / (accel + brake)));
        if (v <= 0) return 0;
        double up = v * v / 2 / accel, down = v * v / 2 / brake;
        if (x <= up) return Math.sqrt(2 * x / accel);
        double flat = v / accel + Math.max(0, total - up - down) / v;
        if (x < total - down) return v / accel + (x - up) / v;
        return flat + v / brake - Math.sqrt(2 * (total - x) / brake);
    }
}
