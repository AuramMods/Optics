package art.arcane.portalforge.api;

/** What a {@link PortalMotion} does after one run. */
public enum PortalRepeat {
    /** Stop at the target placement. */
    ONCE,
    /** Jump back to the start and run again. Use for continuous spins, such as yaw 0 to 360. */
    LOOP,
    /** Run back and forth between the two placements. */
    PING_PONG
}
