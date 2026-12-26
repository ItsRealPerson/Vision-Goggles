package dev.itsrealperson.vision_goggles.api;

/**
 * Defines which assembly minigame profile and step mechanics are used in the Modification Station
 * for a given blueprint.
 *
 * @since 2.0.0
 */
public enum AssemblyMinigameType {
    /** Standard optical goggles: Assemble -> PCB Solder (18 nodes) -> Optical Lens Calibration. */
    GOGGLES,
    /** Tactical flashlight: Assemble (horizontal barrel) -> PCB Solder -> Reflector Calibration. */
    FLASHLIGHT,
    /** Drone/UAV blueprints: Assemble -> 4-Corner Rotor RPM Balancing -> Gyro/Telemetry Lock. */
    DRONE,
    /** Radio/Data-Link blueprints: Assemble -> 3-Line Colored Bus Wiring -> RF Frequency Tuning. */
    DATALINK,
    /** Munitions/ordnance blueprints: Assemble -&gt; Charge/Fuze Preparation -&gt; Arming &amp; Yield Calibration. */
    ORDNANCE,
    /** Surveillance/optical camera blueprints: Assemble -&gt; Sensor Alignment -&gt; Focus &amp; Feed Calibration. */
    CAMERA,
    /** Communications/radar antenna blueprints: Assemble -&gt; Array Wiring -&gt; Signal Phase Alignment. */
    ANTENNA
}
