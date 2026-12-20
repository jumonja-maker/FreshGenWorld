package dev.freshgenerator.core.hydro;

/** Fields read by the drainage model. In the game these are seed-bound native density samplers;
 * in tests they are synthetic. Implementations must be thread-safe and deterministic. */
public interface HydroInputs {
    /** Terrain height before hydrology at a block position, not interpolated. */
    double height(int x, int z);
    /** Continentalness (ocean below about -0.19). */
    double continents(int x, int z);
    /** Regional (zone) temperature, without altitude cooling. */
    double temperature(int x, int z);
    /** Regional humidity on the biome-table axis. */
    double moisture(int x, int z);
    double erosion(int x, int z);
    /** Requires the FG biome climate and a bound coastal connectivity sampler. */
    default boolean wetlandRelief() { return false; }
    /** Open coast excluding offshore formations with their own profile. */
    default boolean coastalBank(int x, int z) { return false; }
    /** Submerged margin of an open coast, excluding enclosed sea-level pockets. */
    default boolean openShelf(int x, int z) { return coastalBank(x, z); }
    /** A position inside a sink - a rift or an active lava crater: no lake fills its basin, the rivers that reach it end
     * on its floor. */
    default boolean sink(int x, int z) { return false; }
    /** How far a position of a sink lies inside it: blocks from the outer edge of a rift's walls, +inf inside a sink with
     * no wall edge to fade toward (a lava crater, synthetic sinks). Read only where sink(x, z) holds. */
    default double sinkInside(int x, int z) { return Double.POSITIVE_INFINITY; }
    /** Whether ground below the sea level at (x, z) holds no sea water: the native fill is off there (a rift and the
     * band beside its walls, a crater bowl closed above the sea level) and only the drainage model's water stands. */
    default boolean seaFree(int x, int z) { return false; }
    /** Whether (x, z) lies near a rift beyond its dry band: no dry ground there may be carved below the sea level (the
     * native fill would make it sea water standing against the dry rift). */
    default boolean riftShore(int x, int z) { return false; }
    /** Where the node of the lattice cell centred on (cx, cz) stands instead of its jittered point: on the floor of a
     * sink narrower than the lattice spacing that crosses the cell (within half blocks of the centre), or null. */
    default int[] snap(int cx, int cz, int half) { return null; }
    /** Share of the rain at (x, z) that soaks into the ground instead of running off, 0..1: the young cones of volcanoes
     * (scoria, ash and broken lava take the rain; their water comes out in springs at the foot). */
    default double infiltration(int x, int z) { return 0; }
    /** Whether (x, z) lies in the doline of a ponor (Landforms.Ponor): a basin whose bottom lies there ends the water
     * that reaches it - no lake, no breach; the stream runs down into it and sinks into the karst. */
    default boolean ponor(int x, int z) { return false; }
    /** How much the doline of a ponor lowers the ground at (x, z) (Landforms.Ponor.drop), 0 elsewhere: the lattice node on
     * its bottom stands that much lower than the ground round it would put it (HydroModel.ponorTakes asks what the node
     * drained without it). */
    default double ponorDepth(int x, int z) { return 0; }
    /** How far a form raises the ground at (x, z) over the ground round it (a karst tower, CoastForms; 0 elsewhere): the
     * valleys are carved into the ground under it, and the form stands on the carved ground. */
    default double formRise(int x, int z) { return 0; }
    /** The karst field at (x, z) (Landforms.karst; karst above Landforms.KARST), or -1 without one. */
    default double karst(int x, int z) { return -1; }
    /** Whether (x, z) lies near the sea (SeaReach.SEA within two cells, matching LandBiomeRules.correct for
     * mangrove_swamp): warm/hot lowlands away from the sea lose mangrove_swamp to desert/savanna/jungle and must not
     * drain as WETLAND either (iter51). Defaults to true for synthetic tests. */
    default boolean seaNear(int x, int z) { return true; }
}
