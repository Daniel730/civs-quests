package dev.daniel730.rpgserver.weapon;

/**
 * Which way the body of a player points on the screens. Each client works this out from how the player
 * walks, and the server's own value does not turn with the steps of a player, so this repeats the rule of
 * the game ({@code LivingEntity.tick} and {@code tickHeadTurn}). Fed once per tick.
 */
final class BodyYaw {

    private static final double STEP = 0.0025;
    private static final float TURN = 0.3f;
    private static final float NECK = 50f;

    private double x;
    private double z;
    private float yaw;

    BodyYaw(double x, double z, float yaw) {
        this.x = x;
        this.z = z;
        this.yaw = yaw;
    }

    float tick(double toX, double toZ, float look, boolean swinging) {
        double dx = toX - x;
        double dz = toZ - z;
        x = toX;
        z = toZ;
        float goal = yaw;
        if (dx * dx + dz * dz > STEP) {
            goal = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
            if (Math.abs(wrap(look - goal)) > 95f) {
                goal -= 180f; // walking backwards
            }
        }
        if (swinging) {
            goal = look;
        }
        yaw += wrap(goal - yaw) * TURN;
        float neck = wrap(look - yaw);
        if (Math.abs(neck) > NECK) {
            yaw += neck - Math.copySign(NECK, neck);
        }
        yaw = wrap(yaw);
        return yaw;
    }

    private static float wrap(float degrees) {
        float turned = degrees % 360f;
        return turned >= 180f ? turned - 360f : turned < -180f ? turned + 360f : turned;
    }
}
