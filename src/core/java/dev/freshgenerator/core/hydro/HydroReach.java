package dev.freshgenerator.core.hydro;

/** One channel reach between two lattice nodes: a smooth centreline (centripetal Catmull-Rom through the
 * jittered nodes), channel width and depth, valley cross-section, bank ceilings measured on the real ground,
 * and - once the node water levels are known - the stepped water profile with riffles, cascades or a
 * waterfall with its plunge pool. */
public final class HydroReach {
    public static final int INTO_CHANNEL = 0, INTO_LAKE = 1, INTO_SEA = 2, TERMINAL = 3;
    static final HydroReach ABSENT = new HydroReach();
    /** Water stays 1 block below the bank top; banks are sampled this far beyond the channel edge. */
    static final double BANK_OFFSET = 1.5, SAMPLE = 2.0, REF_BACK = 8;
    /** Inner gorge of a steep cascade: its walls start SIDE_ABOVE blocks over the local water and rise NOTCH blocks per
     * block (63 degrees) until they meet the valley side. */
    static final double SIDE_ABOVE = 2, NOTCH = 2;
    static final double[] BANK_OFFSETS = {0.7, 1.5, 2.5};

    public final long from, to;
    public final boolean wet;
    private final boolean coastal;
    /** This reach is the main donor of its downstream node (the river continues through it). */
    final boolean mainstem;
    public final int end;
    final double[] px, pz, s;
    public final double length;
    final double w0, w1;
    final int d0, d1;
    public final HydroClimate.Valley valley;
    final double fp, influence;
    /** Cross-section parameters at both ends (interpolated along the reach: no seams at nodes). */
    final double fpA, fpB, bankA, bankB, s1A, s1B, s2A, s2B;
    final double minX, minZ, maxX, maxZ;
    final double[] bankCeil, center;
    /** Signed curvature of the centreline per sample (radians per block, smoothed over about 12 blocks). */
    final double[] bend;
    final double bankCeilMin;
    /** Full profile (with the valley-floor reference) and the core profile (water, ramp and falls only: it never
     * reads another reach's profile, so building profiles never recurses along a river). */
    private volatile Profile profile, core;
    private volatile Pockets pockets;

    private HydroReach() {
        coastal = false;
        from = to = HydroModel.NONE; wet = false; mainstem = false; end = TERMINAL; px = pz = s = bankCeil = center = bend = new double[0];
        length = w0 = w1 = fp = influence = minX = minZ = maxX = maxZ = bankCeilMin = 0; d0 = d1 = 0; valley = null;
        fpA = fpB = bankA = bankB = s1A = s1B = s2A = s2B = 0;
        widthSeed = 0; terraced = false; riverTerraces = false; headRun = 0; big = 0; lipWidth = 0; spread = 1; spreadEnd = 0;
    }

    private HydroReach(long from, long to, boolean wet, boolean mainstem, int end, double[] px, double[] pz, double w0, double w1, int d0, int d1,
                       HydroClimate.Valley valley, HydroClimate.Valley valleyB, BaseTerrain terrain, long seed, boolean spring, int big,
                       boolean coastal) {
        this.coastal = coastal;
        this.from = from; this.to = to; this.wet = wet; this.mainstem = mainstem; this.end = end; this.px = px; this.pz = pz;
        this.w0 = w0; this.w1 = w1; this.d0 = d0; this.d1 = d1; this.valley = valley;
        fpA = valley.floodplain(w0); fpB = valleyB.floodplain(w1); bankA = valley.bank; bankB = valleyB.bank;
        terraced = valley == HydroClimate.Valley.CANYON && valleyB == HydroClimate.Valley.CANYON;
        riverTerraces = !terraced && wet && Math.max(w0, w1) >= TERRACE_FROM && terraceValley(valley) && terraceValley(valleyB);
        s1A = valley.s1; s1B = valleyB.s1; s2A = valley.s2; s2B = valleyB.s2;
        int n = px.length;
        s = new double[n];
        for (int i = 1; i < n; i++) s[i] = s[i - 1] + Math.hypot(px[i] - px[i - 1], pz[i] - pz[i - 1]);
        length = Math.max(1e-6, s[n - 1]);
        headRun = spring ? Math.min(HEAD_RUN, 0.6 * length) : 0;
        widthSeed = HydroModel.hash(seed ^ 0x3D1D7L, HydroModel.ni(from), HydroModel.nj(from));
        // A big waterfall (HydroModel.bigFall): the river spreads over the cap rock toward the lip. Geometry only (the lip
        // itself is placed by the water profile, within the spread).
        this.big = big;
        if (big > 0) {
            double lipW = HydroClimate.clamp(w0 * lipSpread(big), LIP_MIN_WIDTH, LIP_MAX), wb = Math.max(w0, w1);
            lipWidth = lipW;
            spread = Math.max(1, lipW / (wb * (1 + variation(wb))));
            spreadEnd = Math.max(Math.min(LIP_MIN, 0.5 * length), Math.min(0.6 * length, length - POOL_ROOM * bigPoolRadius(lipW, big) - 2));
        } else { lipWidth = 0; spread = 1; spreadEnd = 0; }
        double wmax = maxWidth();
        fp = Math.max(fpA, fpB);
        double reach = valley == HydroClimate.Valley.CANYON && valleyB == HydroClimate.Valley.CANYON ? 40 : HydroClimate.Valley.REACH;
        influence = wmax / 2 + fp + reach;
        double ax = Double.MAX_VALUE, az = Double.MAX_VALUE, bx = -Double.MAX_VALUE, bz = -Double.MAX_VALUE;
        for (int i = 0; i < n; i++) { ax = Math.min(ax, px[i]); bx = Math.max(bx, px[i]); az = Math.min(az, pz[i]); bz = Math.max(bz, pz[i]); }
        minX = ax - influence; minZ = az - influence; maxX = bx + influence; maxZ = bz + influence;
        bankCeil = new double[n];
        center = new double[n];
        double cmin = Double.POSITIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            double tx = px[Math.min(n - 1, i + 1)] - px[Math.max(0, i - 1)], tz = pz[Math.min(n - 1, i + 1)] - pz[Math.max(0, i - 1)];
            double tl = Math.max(1e-9, Math.hypot(tx, tz)), nx = -tz / tl, nz = tx / tl;
            // Banks sampled just beyond the edge, at the bank and a little farther: a low spot anywhere next to the
            // channel caps the level (the containment rule cannot raise natural ground).
            double left = Double.POSITIVE_INFINITY, right = Double.POSITIVE_INFINITY;
            for (double off : BANK_OFFSETS) {
                double half = width(s[i]) / 2 + off;
                left = Math.min(left, terrain.at(px[i] + nx * half, pz[i] + nz * half));
                right = Math.min(right, terrain.at(px[i] - nx * half, pz[i] - nz * half));
            }
            center[i] = terrain.at(px[i], pz[i]);
            // floor(W) <= ceil(H) - 2 (water one block below the bank top) <=> W < H - 1; continuous so that node
            // levels and the valley floor stay continuous.
            bankCeil[i] = Math.min(left, right) - 1 - 1e-6;
            cmin = Math.min(cmin, bankCeil[i]);
        }
        bankCeilMin = wet ? cmin : Double.POSITIVE_INFINITY;
        bend = curvature(px, pz, s);
    }

    /** Signed curvature at every sample: heading change per block, averaged over BEND_SPAN samples each way. */
    static double[] curvature(double[] px, double[] pz, double[] s) {
        int n = px.length;
        double[] raw = new double[n], out = new double[n];
        for (int i = 1; i + 1 < n; i++) {
            double a = Math.atan2(pz[i] - pz[i - 1], px[i] - px[i - 1]), b = Math.atan2(pz[i + 1] - pz[i], px[i + 1] - px[i]);
            double turn = b - a;
            if (turn > Math.PI) turn -= 2 * Math.PI; else if (turn < -Math.PI) turn += 2 * Math.PI;
            raw[i] = turn / Math.max(1e-6, (s[i + 1] - s[i - 1]) / 2);
        }
        for (int i = 0; i < n; i++) {
            double sum = 0; int count = 0;
            for (int j = Math.max(1, i - BEND_SPAN); j <= Math.min(n - 2, i + BEND_SPAN); j++) { sum += raw[j]; count++; }
            out[i] = count == 0 ? 0 : sum / count;
        }
        return out;
    }
    static final int BEND_SPAN = 3;

    static HydroReach build(HydroModel m, long key) {
        int ch = m.channel(key);
        if (ch == 0) return null;
        long dn = m.down(key), to;
        int end;
        if (dn == HydroModel.NONE) return null;
        if (dn == HydroModel.OCEAN_ID || dn == HydroModel.BASIN_FLAG) {
            byte r = m.receiver(key);
            if (r < 0 || r >= 8) return null;
            to = HydroModel.nb(key, r);
            if (dn == HydroModel.OCEAN_ID) end = INTO_SEA;
            else {
                HydroModel.Group g = m.decided(m.basinOf(key));
                end = g.state == HydroModel.Group.LAKE || g.state == HydroModel.Group.POND ? INTO_LAKE : TERMINAL;
            }
        } else {
            to = dn;
            end = m.ocean(to) ? INTO_SEA : INTO_CHANNEL;
        }
        boolean wet = ch == 2;
        HydroClimate.Setting s0 = m.setting(key);
        double w0, w1; int d0, d1;
        if (wet) {
            w0 = HydroClimate.width(m.widthK(key), m.flow(key)); d0 = HydroClimate.depth(m.depthK(key), m.flow(key));
            if (end == INTO_CHANNEL && m.channel(to) == 2) { w1 = HydroClimate.width(m.widthK(to), m.flow(to)); d1 = HydroClimate.depth(m.depthK(to), m.flow(to)); }
            else { w1 = w0; d1 = d0; }
        } else {
            w0 = HydroClimate.dryWidth(m.widthK(key), m.area(key)); d0 = HydroClimate.dryDepth(m.area(key));
            if (end == INTO_CHANNEL && m.channel(to) > 0) { w1 = HydroClimate.dryWidth(m.widthK(to), m.area(to)); d1 = HydroClimate.dryDepth(m.area(to)); }
            else { w1 = w0; d1 = d0; }
        }
        double[] p1 = m.pathPoint(key), p2 = end == INTO_CHANNEL ? m.pathPoint(to) : new double[]{m.x(to), m.z(to)};
        double x1 = p1[0], z1 = p1[1], x2 = p2[0], z2 = p2[1];
        long md = m.mainDonor(key);
        double[] p0 = md != HydroModel.NONE ? m.pathPoint(md) : null;
        double x0 = p0 != null ? p0[0] : 2 * x1 - x2, z0 = p0 != null ? p0[1] : 2 * z1 - z2;
        double x3 = 2 * x2 - x1, z3 = 2 * z2 - z1;
        if (end == INTO_CHANNEL) {
            long dd = m.down(to);
            if (dd != HydroModel.NONE && dd != HydroModel.OCEAN_ID && dd != HydroModel.BASIN_FLAG) { double[] p3 = m.pathPoint(dd); x3 = p3[0]; z3 = p3[1]; }
        }
        int n = Math.max(4, (int) Math.ceil(Math.hypot(x2 - x1, z2 - z1) / SAMPLE)) + 1;
        double[] px = new double[n], pz = new double[n];
        catmullRom(x0, z0, x1, z1, x2, z2, x3, z3, px, pz);
        // Meanders of rivers and the bends of creeks and washes (shared field: reaches meeting at a node move it
        // identically). Every reach moves with the parameters of its own nodes, a dry wash ending at a wet node with
        // the wet node's, so that its end stays on the channel it joins.
        double mw0 = meanderWidth(m, key), mw1 = end == INTO_CHANNEL && m.channel(to) > 0 ? meanderWidth(m, to) : mw0;
        boolean nextNode = end == INTO_CHANNEL || end == INTO_SEA;
        double slope0 = m.slope(key), slope1 = nextNode ? m.slope(to) : 0;
        meander(px, pz, mw0, mw1, flatness(slope0), nextNode ? flatness(slope1) : 0, m.seed,
                torrentWeight(slope0, m.h(key)), nextNode ? torrentWeight(slope1, m.h(to)) : 0);
        if (wet) {
            if (end == INTO_SEA) landfall(m, px, pz);
            long bendHash = HydroModel.hash(m.seed ^ 0x42315caL, HydroModel.ni(key), HydroModel.nj(key));
            if (end == INTO_CHANNEL && Math.max(w0, w1) < 7) {
                double relief = Math.max(HydroClimate.smooth(.075, .16, Math.max(slope0, slope1)),
                        HydroClimate.smooth(110, 142, Math.min(m.h(key), m.h(to))));
                softenStraightRun(px, pz, Math.max(w0, w1), relief, bendHash);
            }
            // Lowland, lake-inflow, and coastal reaches with collinear endpoints (including single-step reaches)
            // can still collapse into ruler-straight ditches; give straight runs a gentle C1-exact bend.
            softenLowlandStraightRun(px, pz, Math.max(w0, w1), bendHash);
        }
        avoidForms(m, px, pz, Math.max(w0, w1) * 0.75 + 3);
        HydroClimate.Valley valley = HydroClimate.valley(s0, wet, m.slope(key), m.h(key));
        HydroClimate.Valley valleyB = end == INTO_CHANNEL && m.channel(to) > 0
                ? HydroClimate.valley(m.setting(to), m.channel(to) == 2, m.slope(to), m.h(to)) : valley;
        // River mouths open into a broad low valley (the last reach, and the end of the reach before it).
        if (end == INTO_SEA) valley = valleyB = HydroClimate.Valley.ESTUARY;
        else if (end == INTO_CHANNEL && m.down(to) == HydroModel.OCEAN_ID) valleyB = HydroClimate.Valley.ESTUARY;
        boolean mainstem = end == INTO_CHANNEL && m.mainDonor(to) == key;
        // A big waterfall on this reach, and the gorge below one: steep walls instead of the open valley of the slope (the
        // river runs up to the fall's height below its node level there, HydroModel.gorgeDepth).
        int big = wet && end == INTO_CHANNEL && m.channel(to) == 2 ? m.bigFall(key) : 0;
        if (wet && end == INTO_CHANNEL && m.channel(to) == 2) {
            if (big == 0 && m.gorgeDepth(key) >= GORGE_MIN) valley = HydroClimate.Valley.GORGE;
            if (big > 0 || m.gorgeDepth(to) >= GORGE_MIN) valleyB = HydroClimate.Valley.GORGE;
        }
        return new HydroReach(key, to, wet, mainstem, end, px, pz, w0, w1, d0, d1, valley, valleyB, m.terrain, m.seed,
                wet && m.springHead(key), big, wet && big == 0 && m.h(key) < 80 && coastal(m, key));
    }

    private static boolean coastal(HydroModel m, long node) {
        for (int i = 0; i < 4; i++) {
            node = m.down(node);
            if (node == HydroModel.NONE || node == HydroModel.BASIN_FLAG) return false;
            if (node == HydroModel.OCEAN_ID || m.ocean(node)) return true;
        }
        return false;
    }

    /** A drainage node is the average of five ground samples. The actual river endpoint,
     * after meandering, may still be on a sand bar. Steer the lower course into a submerged
     * patch before the cross sections, banks, water profile or delta are computed. */
    static void landfall(HydroModel m, double[] x, double[] z) {
        int n = x.length - 1;
        int ex = (int) Math.round(x[n]), ez = (int) Math.round(z[n]);
        if (m.terrain.at(ex, ez) <= HydroModel.SEA_WATER - .5 && openWater(m, ex, ez)) return;
        double dx = x[n] - x[0], dz = z[n] - z[0], len = Math.max(1, Math.hypot(dx, dz));
        double best = Double.POSITIVE_INFINITY, ox = 0, oz = 0;
        for (int r = 2; r <= 28 && r <= best + 1; r += 2) {
            for (int a = 0; a < 24; a++) {
                double angle = a * (Math.PI / 12);
                int bx = ex + (int) Math.round(r * Math.cos(angle)), bz = ez + (int) Math.round(r * Math.sin(angle));
                double vx = bx - x[n], vz = bz - z[n];
                double forward = (vx * dx + vz * dz) / len;
                if (forward < -.45 * len || m.terrain.at(bx, bz) > HydroModel.SEA_WATER - 1
                        || m.inputs.seaFree(bx, bz) || m.inputs.sink(bx, bz)) continue;
                // A margin around the target rejects isolated spots at the edge of a bank.
                double rim = Math.max(Math.max(m.terrain.at(bx + 2, bz), m.terrain.at(bx - 2, bz)),
                        Math.max(m.terrain.at(bx, bz + 2), m.terrain.at(bx, bz - 2)));
                if (rim > HydroModel.SEA_WATER) continue;
                double ridge = 0;
                for (int j = 1; j < r; j += 2) {
                    double t = (double) j / r;
                    double h = m.terrain.at(x[n] + vx * t, z[n] + vz * t);
                    ridge = Math.max(ridge, h - HydroModel.SEA_LEVEL);
                }
                double score = r + .62 * (r - forward) + 2 * ridge;
                if (score < best && openWater(m, bx, bz)) { best = score; ox = vx; oz = vz; }
            }
        }
        if (!Double.isFinite(best)) return;
        int start = Math.max(0, n - (int) Math.ceil((12 + Math.hypot(ox, oz)) / SAMPLE));
        for (int i = start + 1; i <= n; i++) {
            double k = HydroClimate.smooth(start, n, i);
            x[i] += ox * k;
            z[i] += oz * k;
        }
    }

    /** A low spot can be a closed pocket between two beach ridges. Follow the actual
     * submerged terrain to deep water or out of the local shore band. Four-neighbour
     * connectivity is deliberate: fluid cannot cross a block corner. Uses no HydroField
     * queries because the reach is still under construction. */
    static boolean openWater(HydroModel m, int x, int z) {
        final int radius = 16, side = 2 * radius + 1;
        double centre = m.terrain.at(x, z);
        if (centre > HydroModel.SEA_WATER || m.inputs.seaFree(x, z)) return false;
        if (centre < HydroModel.SEA_WATER - 5) return true;
        boolean[] seen = new boolean[side * side];
        int[] queue = new int[seen.length];
        queue[0] = radius * side + radius;
        seen[queue[0]] = true;
        int tail = 1;
        for (int head = 0; head < tail; head++) {
            for (int d = 0; d < 4; d++) {
                int j = queue[head] + (d == 0 ? 1 : d == 1 ? -1 : d == 2 ? side : -side);
                if (seen[j]) continue;
                seen[j] = true;
                int dx = j % side - radius, dz = j / side - radius;
                double h = m.terrain.at(x + dx, z + dz);
                if (h > HydroModel.SEA_WATER || m.inputs.seaFree(x + dx, z + dz)) continue;
                if (Math.abs(dx) == radius || Math.abs(dz) == radius || h < HydroModel.SEA_WATER - 5) return true;
                queue[tail++] = j;
            }
        }
        return false;
    }
    /** Depth below the natural node level from which a reach runs in the gorge of a big waterfall (blocks). */
    static final double GORGE_MIN = 3;

    /** The channel goes round the karst towers (HydroInputs.formRise) instead of through them: the lattice nodes keep off
     * a tower (it stands high), but the smooth curve between two nodes clipped 1-2 % of the towers and its channel cut a
     * slot through them (audit of aed8b0a2, seed 8675309 X-5755 Z3752, seed 42 X-499 Z8862). The sample whose channel
     * (half width half) needs the largest sideways offset to keep off a tower (its nearer free side) moves by it, and the
     * samples round it by a smooth bump AVOID_RUN times as long as the offset each way, all along that sample's normal;
     * up to AVOID_ROUNDS rounds. Offsets along the normals of moved neighbours (the first version) turned a short reach
     * into a zigzag - a grid of channels round the tower foot - and along the local normals of a winding creek into
     * loops. The bump fades out over the last AVOID_TAPER blocks: the nodes and the joins with the next reaches stay
     * (path points keep off the towers themselves, HydroModel.offForms). */
    static void avoidForms(HydroModel m, double[] px, double[] pz, double half) {
        int n = px.length;
        if (n < 5) return;
        double length = 0;
        for (int i = 1; i < n; i++) length += Math.sqrt((px[i] - px[i - 1]) * (px[i] - px[i - 1]) + (pz[i] - pz[i - 1]) * (pz[i] - pz[i - 1]));
        double step = length / (n - 1);
        if (step < 1e-9) return;
        // One bump per round, round the sample that needs the largest offset, along that sample's normal: a displacement
        // in one direction with a slope below 1 never folds the line (offsets along the local normals of a winding creek
        // did: loops where the offset exceeded the radius of a bend).
        for (int round = 0; round < AVOID_ROUNDS; round++) {
            int worst = -1; double worstOff = 0, wx = 0, wz = 0;
            for (int i = 1; i < n - 1; i++) {
                double tx = px[i + 1] - px[i - 1], tz = pz[i + 1] - pz[i - 1], tl = Math.sqrt(tx * tx + tz * tz);
                if (tl < 1e-9) continue;
                double ax = -tz / tl, az = tx / tl;
                if (clear(m, px[i], pz[i], ax, az, half)) continue;
                double l = freeOffset(m, px[i], pz[i], ax, az, half, 1), r = freeOffset(m, px[i], pz[i], ax, az, half, -1);
                if (l <= 0 && r <= 0) continue;
                boolean toLeft = r <= 0 || (l > 0 && l <= r);
                double d = toLeft ? l : r;
                if (d > worstOff) { worstOff = d; worst = i; double sg = toLeft ? 1 : -1; wx = ax * sg; wz = az * sg; }
            }
            if (worst < 0) return;
            double run = Math.max(AVOID_SPREAD, AVOID_RUN * worstOff);
            for (int i = 1; i < n - 1; i++) {
                double t = Math.abs(i - worst) * step / run;
                if (t >= 1) continue;
                double s = worstOff * 0.5 * (1 + Math.cos(Math.PI * t)) * HydroClimate.smooth(0, AVOID_TAPER, Math.min(i, n - 1 - i) * step);
                px[i] += wx * s; pz[i] += wz * s;
            }
        }
        // Between several towers a local push can move the bend back into the
        // previous obstacle. Compare complete passes before cutting through rock.
        routeBetweenTowers(m.inputs, px, pz, half);
    }

    static void routeBetweenTowers(HydroInputs inputs, double[] x, double[] z, double clearance) {
        int n = x.length - 1;
        double dx = x[n] - x[0], dz = z[n] - z[0], span = Math.hypot(dx, dz);
        if (span < 4) return;
        double half = Math.max(1, (clearance - 3) * .85);
        double best = obstruction(inputs, x, z, half);
        if (best <= 1) return;
        double nx = -dz / span, nz = dx / span;
        double[] ax = x.clone(), az = z.clone();
        // A single-valued offset along the chord cannot fold the stream back
        // on itself. Try both sides, including passes nearer either endpoint.
        for (int step = 0; step <= Math.min(AVOID_MAX, span * .55); step++) {
            for (int sign = -1; sign <= 1; sign += 2) {
                for (int skew = -1; skew <= 1; skew++) {
                    if (step == 0 && (sign > 0 || skew != 0)) continue;
                    for (int i = 1; i < n; i++) {
                        double t = (double) i / n, bell = 4 * t * (1 - t);
                        double offset = sign * step * bell * (1 + skew * (t - .5));
                        ax[i] = x[0] + dx * t + nx * offset;
                        az[i] = z[0] + dz * t + nz * offset;
                    }
                    double score = obstruction(inputs, ax, az, half) + .015 * step * step;
                    if (score >= best) continue;
                    best = score;
                    System.arraycopy(ax, 1, x, 1, n - 1);
                    System.arraycopy(az, 1, z, 1, n - 1);
                }
            }
            if (best <= .015 * (step + 1) * (step + 1)) break;
        }
    }

    /** Sample the bed as well as both banks. A route that only clears the
     * centre line can still undercut a whole face when the plunge pool widens. */
    private static double obstruction(HydroInputs inputs, double[] x, double[] z, double half) {
        double sum = 0, peak = 0;
        for (int i = 1; i < x.length - 1; i++) {
            double dx = x[i+1] - x[i-1], dz = z[i+1] - z[i-1], len = Math.max(1e-6, Math.hypot(dx, dz));
            for (int k = -2; k <= 2; k++) {
                double f = k * half / len;
                double h = inputs.formRise((int) Math.floor(x[i] - f * dz), (int) Math.floor(z[i] + f * dx));
                if (Math.abs(k) == 2) h *= .15;
                peak = Math.max(peak, h);
                sum += h * h;
            }
        }
        return peak * peak + sum / x.length;
    }
    /** The smallest sideways offset (blocks, 1..AVOID_MAX) toward side sg at which the channel keeps off every form;
     * 0 when none within AVOID_MAX does (the channel stays: a bend that large would leave the valley). */
    private static double freeOffset(HydroModel m, double x, double z, double nx, double nz, double half, int sg) {
        for (double d = 1; d <= AVOID_MAX; d += 1) if (clear(m, x + nx * d * sg, z + nz * d * sg, nx, nz, half)) return d;
        return 0;
    }
    /** Whether a channel of half width half at (x, z) across the normal (nx, nz) keeps off every form. */
    private static boolean clear(HydroModel m, double x, double z, double nx, double nz, double half) {
        return m.inputs.formRise((int) Math.floor(x), (int) Math.floor(z)) <= 0.5
                && m.inputs.formRise((int) Math.floor(x + nx * half), (int) Math.floor(z + nz * half)) <= 0.5
                && m.inputs.formRise((int) Math.floor(x - nx * half), (int) Math.floor(z - nz * half)) <= 0.5;
    }
    static final double AVOID_MAX = 32;
    static final int AVOID_ROUNDS = 3;
    /** Smallest half length of the bend round a tower (blocks), and its length per block of offset. */
    static final double AVOID_SPREAD = 10, AVOID_RUN = 2.5;
    /** The bend fades out over this many blocks at both ends of the reach. */
    static final double AVOID_TAPER = 6;

    /** Meanders (audit 23.11 B-8: reaches were straight between lattice nodes). A smooth seeded displacement field
     * with a wavelength of ~11 channel widths (Leopold & Wolman 1960) moves the centreline of wide rivers on flat
     * ground. Creeks get a second field with a wavelength of CREEK_WAVE widths (30-90 blocks): bends on flat ground,
     * a gentler wiggle on slopes (confined channels are less sinuous but never ruler-straight), fading out for
     * rivers 5-11 wide - creeks ran as straight lines for hundreds of blocks and showed a staircase on every
     * diagonal (player report 23.11). The fields depend only on the position, the width and the flatness, which are
     * equal for every reach at a shared node: confluences and reach joints stay put relative to each other. The
     * summed displacement gradient stays well below 1, so the line never folds. */
    static void meander(double[] px, double[] pz, double w0, double w1, double f0, double f1, long seed) {
        meander(px, pz, w0, w1, f0, f1, seed, 1 - f0, 1 - f1);
    }

    static void meander(double[] px, double[] pz, double w0, double w1, double f0, double f1,
                        long seed, double steep0, double steep1) {
        int n = px.length;
        for (int i = 0; i < n; i++) {
            double t = n == 1 ? 0 : i / (double) (n - 1);
            double w = w0 + (w1 - w0) * t, flat = f0 + (f1 - f0) * t, x = px[i], z = pz[i], dx = 0, dz = 0;
            double amp = MEANDER_AMP * flat * HydroClimate.smooth(MEANDER_W0, MEANDER_W1, w);
            if (amp > 0) {
                double l = HydroClimate.clamp(11 * w, 80, 320);
                dx += amp * l * gradientNoise(seed ^ 0x6D65616EL, x / l, z / l);
                dz += amp * l * gradientNoise(seed ^ 0x64657273L, x / l, z / l);
            }
            double torrent = (steep0 + (steep1 - steep0) * t) * (1 - HydroClimate.smooth(4, 7, w));
            double creek = CREEK_AMP * (CREEK_STEEP + (1 - CREEK_STEEP) * flat) * (1 - HydroClimate.smooth(CREEK_W0, CREEK_W1, w));
            if (creek > 0) {
                double l = HydroClimate.clamp(CREEK_WAVE * w, CREEK_L0, CREEK_L1);
                // Enough space between spurs for the thalweg to pass behind the next bank.
                creek += .095 * torrent;
                dx += creek * l * gradientNoise(seed ^ 0x637265656BL, x / l, z / l);
                dz += creek * l * gradientNoise(seed ^ 0x7769676CL, x / l, z / l);
            }
            // Short deflections around rock ribs. The long meander alone is sub-block on
            // steep streams. Both scales sample world space so all tributaries meet at a node.
            double rib = 2.8 * torrent;
            if (rib > 0) {
                dx += rib * gradientNoise(seed ^ 0x65b0a124L, x / 16, z / 16);
                dz += rib * gradientNoise(seed ^ 0x24d23a87L, x / 16, z / 16);
            }
            px[i] = x + dx; pz[i] = z + dz;
        }
    }
    /** A narrow, nearly straight reach can snap to parallel banks for its whole
     * length. Give only these reaches one shallow bend. Displacing perpendicular
     * to the chord preserves forward progress. Keep both endpoint tangents exact. */
    static void softenStraightRun(double[] x, double[] z, double width, double relief, long hash) {
        int last = x.length - 1;
        if (last < 6 || relief <= 0 || width >= 7) return;
        double dx = x[last] - x[0], dz = z[last] - z[0], len = Math.hypot(dx, dz);
        if (len <= 14) return;
        double nx = -dz / len, nz = dx / len, dev = 0;
        for (int i = 1; i < last; i++) {
            double offset = (x[i] - x[0]) * nx + (z[i] - z[0]) * nz;
            if (Math.abs(offset) > Math.abs(dev)) dev = offset;
        }
        double strength = relief * HydroClimate.smooth(14, 26, len) *
                (1 - HydroClimate.smooth(4, 7, width)) * (1 - HydroClimate.smooth(.45, 1.55, Math.abs(dev)));
        if (strength <= 0) return;
        double side = Math.abs(dev) > .18 ? Math.signum(dev) : ((hash & 1) == 0 ? 1 : -1);
        double lift = side * strength * (1.15 + .55 * ((hash >>> 11) * 0x1.0p-53));
        for (int i = 2; i < last - 1; i++) {
            double t = (i - 1.) / (last - 2);
            double arch = 4 * t * (1 - t);
            x[i] += nx * lift * arch * arch;
            z[i] += nz * lift * arch * arch;
        }
    }

    /** Breaks up ruler-straight lowland, lake-inflow, and single-step coastal reaches without moving endpoints
     * or altering endpoint tangents (C1-exact taper). Only touches reaches whose interior deviates less than ~2.4
     * blocks from their chord. */
    static void softenLowlandStraightRun(double[] x, double[] z, double width, long hash) {
        int last = x.length - 1;
        if (last < 6 || width >= 14) return;
        double dx = x[last] - x[0], dz = z[last] - z[0], len = Math.hypot(dx, dz);
        if (len <= 16) return;
        double nx = -dz / len, nz = dx / len, dev = 0;
        for (int i = 1; i < last; i++) {
            double offset = (x[i] - x[0]) * nx + (z[i] - z[0]) * nz;
            if (Math.abs(offset) > Math.abs(dev)) dev = offset;
        }
        double straightness = 1 - HydroClimate.smooth(0.6, 2.4, Math.abs(dev));
        double strength = straightness * HydroClimate.smooth(16, 30, len) * (1 - HydroClimate.smooth(8, 14, width));
        if (strength <= 0) return;
        double side = Math.abs(dev) > 0.25 ? Math.signum(dev) : ((hash & 1) == 0 ? 1 : -1);
        double u1 = ((hash >>> 11) & 0xFFFFFL) / (double) 0x100000L;
        double u2 = ((hash >>> 31) & 0xFFFFFL) / (double) 0x100000L;
        double amp = Math.min(len * 0.14, 1.8 + 1.6 * u1) * strength;
        double sWave = (u2 - 0.5) * 1.1 * amp;
        for (int i = 2; i < last - 1; i++) {
            double t = (i - 1.) / (last - 2);
            double arch = 4 * t * (1 - t);
            double env = arch * arch;
            double shift = side * amp * env + sWave * Math.sin(2 * Math.PI * t) * arch;
            x[i] += nx * shift;
            z[i] += nz * shift;
        }
    }

    static final double MEANDER_AMP = 0.22, MEANDER_W0 = 3, MEANDER_W1 = 9;
    /** On steep ground the bends keep a quarter of their amplitude: a torrent follows the fall line, and a creek moved
     * onto the side slope of its gully had a low downhill bank (audit 24.11 V-2). */
    static final double CREEK_AMP = 0.28, CREEK_STEEP = 0.25, CREEK_W0 = 5, CREEK_W1 = 11, CREEK_WAVE = 12, CREEK_L0 = 30, CREEK_L1 = 90;
    /** Width that sets the bends at a node: the wet width of a wet node, the wash width of a dry one. */
    static double meanderWidth(HydroModel m, long key) {
        return m.channel(key) == 2 ? HydroClimate.width(m.widthK(key), m.flow(key)) : HydroClimate.dryWidth(m.widthK(key), m.area(key));
    }
    // A quiet reach in a hanging valley still winds between spurs. Even in the uplands,
    // leave flat basins alone and blend continuously at shared channel nodes.
    static double torrentWeight(double slope, double height) {
        return Math.max(HydroClimate.smooth(.075, .16, slope),
                .82 * HydroClimate.smooth(110, 150, height) * HydroClimate.smooth(.018, .06, slope));
    }
    /** Flat-ground weight of a node (lowland reaches meander; hill and mountain valleys do not). */
    static double flatness(double slope) { return 1 - HydroClimate.smooth(0.010, 0.025, slope); }
    /** Smooth 2-D gradient noise in about [-0.71, 0.71] (quintic fade, seeded gradients). */
    static double gradientNoise(long seed, double x, double z) {
        int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
        double fx = x - ix, fz = z - iz, u = fade(fx), v = fade(fz);
        double a = grad(seed, ix, iz, fx, fz), b = grad(seed, ix + 1, iz, fx - 1, fz);
        double c = grad(seed, ix, iz + 1, fx, fz - 1), d = grad(seed, ix + 1, iz + 1, fx - 1, fz - 1);
        double ab = a + (b - a) * u, cd = c + (d - c) * u;
        return ab + (cd - ab) * v;
    }
    private static double fade(double t) { return t * t * t * (t * (t * 6 - 15) + 10); }
    private static double grad(long seed, int ix, int iz, double dx, double dz) {
        double angle = (HydroModel.hash(seed, ix, iz) >>> 11) * 0x1.0p-53 * 2 * Math.PI;
        return Math.cos(angle) * dx + Math.sin(angle) * dz;
    }

    /** Centripetal Catmull-Rom from P1 to P2 (no cusps or self-intersections). */
    static void catmullRom(double x0, double z0, double x1, double z1, double x2, double z2, double x3, double z3, double[] ox, double[] oz) {
        double t0 = 0, t1 = t0 + Math.sqrt(Math.max(1e-9, Math.hypot(x1 - x0, z1 - z0)));
        double t2 = t1 + Math.sqrt(Math.max(1e-9, Math.hypot(x2 - x1, z2 - z1)));
        double t3 = t2 + Math.sqrt(Math.max(1e-9, Math.hypot(x3 - x2, z3 - z2)));
        int n = ox.length;
        for (int i = 0; i < n; i++) {
            double t = t1 + (t2 - t1) * i / (n - 1);
            double a1x = (t1 - t) / (t1 - t0) * x0 + (t - t0) / (t1 - t0) * x1, a1z = (t1 - t) / (t1 - t0) * z0 + (t - t0) / (t1 - t0) * z1;
            double a2x = (t2 - t) / (t2 - t1) * x1 + (t - t1) / (t2 - t1) * x2, a2z = (t2 - t) / (t2 - t1) * z1 + (t - t1) / (t2 - t1) * z2;
            double a3x = (t3 - t) / (t3 - t2) * x2 + (t - t2) / (t3 - t2) * x3, a3z = (t3 - t) / (t3 - t2) * z2 + (t - t2) / (t3 - t2) * z3;
            double b1x = (t2 - t) / (t2 - t0) * a1x + (t - t0) / (t2 - t0) * a2x, b1z = (t2 - t) / (t2 - t0) * a1z + (t - t0) / (t2 - t0) * a2z;
            double b2x = (t3 - t) / (t3 - t1) * a2x + (t - t1) / (t3 - t1) * a3x, b2z = (t3 - t) / (t3 - t1) * a2z + (t - t1) / (t3 - t1) * a3z;
            ox[i] = (t2 - t) / (t2 - t1) * b1x + (t - t1) / (t2 - t1) * b2x;
            oz[i] = (t2 - t) / (t2 - t1) * b1z + (t - t1) / (t2 - t1) * b2z;
        }
        ox[0] = x1; oz[0] = z1; ox[n - 1] = x2; oz[n - 1] = z2;
    }

    /** Channel width along the reach: the downstream-geometry width, varied along small channels (pools wider,
     * riffles narrower) by a seeded noise that fades out at both nodes - no constant-width canals, no seams at the
     * nodes (audit 22.11 G-2). */
    double width(double arc) {
        double t = Math.min(1, Math.max(0, arc / length)), base = w0 + (w1 - w0) * t;
        double amp = variation(base) * HydroClimate.clamp((14 - base) / 8, 0.3, 1) * Math.sin(Math.PI * t);
        double bank = noise1(arc / 18.0);
        if (coastal && base < 8) {
            // Alternating constrictions and short scour pockets at the foot of the valley.
            // The envelope stays inside maxWidth and is zero at both reach joins.
            double pocket = noise1(arc / 5.4 + 29);
            double weight = 1 - HydroClimate.smooth(5, 8, base);
            bank += weight * (Math.clamp(.43 + .60 * bank + 1.12 * pocket, -.45, 1.) - bank);
            amp += weight * (variation(base) * Math.sin(Math.PI * t) - amp);
        }
        if (!coastal && wet && base < 7 && end == INTO_CHANNEL &&
                (valley == HydroClimate.Valley.V || valley == HydroClimate.Valley.U || valley == HydroClimate.Valley.GORGE)) {
            // Alternate constrictions and short scour pockets. Keep the old width bound
            // used by the spatial index and taper to the exact node width at both ends.
            double detail = noise1(arc / 3.5 + 143);
            double narrow = 1 - HydroClimate.smooth(4, 7, base);
            double pocket = Math.clamp(.12 + 2.1 * detail, -1., 1.);
            bank += .95 * narrow * (pocket - bank);
            // Very short reaches still need a full-width scour pocket between shared nodes.
            amp *= 1 + narrow * (1 - Math.sin(Math.PI * t));
        }
        double w = Math.max(MIN_ARC_WIDTH, base * (1 + amp * bank));
        if (big > 0) w += (lipWidth - w) * spreadAt(arc);
        // A spring starts as a trickle and widens with the water it gathers (audit 28.11: the first section of a stream
        // was 3-4 blocks of water at once).
        return arc < headRun ? HEAD_WIDTH + (w - HEAD_WIDTH) * HydroClimate.smooth(0, headRun, arc) : w;
    }
    /** Planned big waterfall on this reach (its height, HydroModel.bigFall) or 0. */
    final int big;
    /** Width of the curtain of a big waterfall (the channel at its lip), the bound it sets on maxWidth (as a factor of the
     * widest base width) and the last arc of the full spread (the lip lies at or before it). */
    final double lipWidth, spread, spreadEnd;
    /** Weight of the spread over the cap rock: from 0 at the node to 1 over SPREAD_RISE blocks, back to 0 over SPREAD_FADE
     * blocks past spreadEnd (the plunge pool is wider there anyway); the channel blends to lipWidth by it. */
    double spreadAt(double arc) {
        return HydroClimate.smooth(0, SPREAD_RISE, arc) * (1 - HydroClimate.smooth(spreadEnd, spreadEnd + SPREAD_FADE, arc));
    }
    /** Width factor of a river over the cap rock above a big waterfall of a given height: wide and shallow on rock it cannot
     * cut (the Zambezi above the Victoria Falls, the Niagara above the Horseshoe): 2 to 2.6 times its width. */
    static double lipSpread(int height) { return 2.0 + 0.6 * HydroClimate.smooth(BIG_LOW, 24, height); }
    /** Plunge pool radius of a big waterfall from the width of its curtain and its height. */
    static double bigPoolRadius(double lipWidth, int height) { return HydroClimate.clamp(lipWidth / 2 + 2 + height / 6.0, 4, BIG_POOL_R); }
    static final double LIP_MAX = 22, LIP_MIN_WIDTH = 10, LIP_MIN = 8, SPREAD_RISE = 10, SPREAD_FADE = 8, POOL_ROOM = 2.4, BIG_POOL_R = 15, BIG_LOW = 8;
    /** Width of a spring's water at its very start and the run over which it widens to the stream's own width. Every
     * cell the centreline crosses lies within 0.71 of it; the channel floor (bed + 1.4 u^2 for a 1-deep creek, u =
     * distance / half width) stays under the water there only for a half width of 0.84 and more - at 1.5 a column on
     * the axis stood a hair above its water (HydroModelTest rugged seed 3, X724 Z-492). */
    static final double HEAD_WIDTH = 1.8, HEAD_RUN = 28;
    /** Shortest run of a spring's water before its first waterfall. */
    static final double HEAD_FALL_MIN = 6;
    /** Run of the widening at a spring (0: not a spring). */
    final double headRun;
    /** Relative width variation along a reach: WIDTH_VARIATION for rivers, more for creeks (pools and riffles). The
     * widest point, base * (1 + variation), grows with the base width, so maxWidth() bounds every reach. */
    static double variation(double base) { return WIDTH_VARIATION + CREEK_VARIATION * (1 - HydroClimate.smooth(4, 8, base)); }
    static final double WIDTH_VARIATION = 0.22, CREEK_VARIATION = 0.10, MIN_ARC_WIDTH = 2;
    final long widthSeed;
    /** Smooth seeded 1-D value noise in [-1, 1]. */
    private double noise1(double u) {
        int i = (int) Math.floor(u); double f = u - i, sm = f * f * (3 - 2 * f);
        double a = (HydroModel.hash(widthSeed, i, 0) >>> 11) * 0x1.0p-53, b = (HydroModel.hash(widthSeed, i + 1, 0) >>> 11) * 0x1.0p-53;
        return (a + (b - a) * sm) * 2 - 1;
    }
    private double lerp(double a, double b, double arc) { return a + (b - a) * Math.min(1, Math.max(0, arc / length)); }
    double floodplainAt(double arc) { return lerp(fpA, fpB, arc); }
    double bankAt(double arc) { return lerp(bankA, bankB, arc); }
    /** Valley-side rise x blocks beyond the floodplain at an arc position. */
    double riseAt(double arc, double x) {
        if (x <= 0) return 0;
        double r = lerp(s1A, s1B, arc) * x + lerp(s2A, s2B, arc) * x * x;
        // Badlands canyons: stepped walls (ledges every TERRACE blocks) instead of one smooth slope (audit 23.11 B-9).
        if (terraced) { double u = r / TERRACE, f = u - Math.floor(u); r = TERRACE * (Math.floor(u) + HydroClimate.smooth(0.55, 1, f)); }
        // River terraces of a large valley (user request 08.12): the old floodplains the river cut down through stand as one
        // or two steps over the present one - a flat tread, then a riser - before the valley side goes on (the Rhine, the
        // Thames). Only cut (a tread is lower than the slope it replaces), always above the bank: no water changes.
        // The height of a step and its strength follow the width of the river along the reach (continuous over the joints
        // of reaches): none under TERRACE_FROM blocks of width, full from TERRACE_FULL.
        else if (riverTerraces) {
            double width = w0 + (w1 - w0) * Math.clamp(arc / Math.max(1e-9, length), 0, 1);
            double k = HydroClimate.smooth(TERRACE_FROM, TERRACE_FULL, width), h = Math.clamp(2.5 + 0.25 * width, 4, 6.5);
            if (k > 0 && r < 2 * h) {
                double u = r / h, f = u - Math.floor(u);
                r += (h * (Math.floor(u) + HydroClimate.smooth(TREAD, 1, f)) - r) * k;
            }
        }
        return r;
    }
    /** Whether the valley of the reach may carry river terraces, the share of each step that is its flat tread and the
     * widths of the river over which they come in. */
    final boolean riverTerraces;
    static final double TREAD = 0.6, TERRACE_FROM = 6, TERRACE_FULL = 9;
    static final double TERRACE = 6;
    static boolean terraceValley(HydroClimate.Valley v) {
        return v == HydroClimate.Valley.LOWLAND || v == HydroClimate.Valley.HILL || v == HydroClimate.Valley.U;
    }
    final boolean terraced;
    int depth(double arc) { return (int) Math.round(d0 + (d1 - d0) * Math.min(1, Math.max(0, arc / length))); }
    public double bankCeiling() { return bankCeilMin; }
    /** Top water block of a wet reach at an arc position, NO_WATER for a dry one. */
    int waterLevel(HydroModel m, double arc) { return wet ? profile(m).waterAt(arc) : HydroModel.NO_WATER; }
    /** Leave room for the block of flowing water that forms in front of a
     * source. In an overcut approach, follow up to two further samples of
     * the same descending channel. Never dig a hole through the rock lip
     * or use a nearby stream as the receiving level. */
    int sourceLevel(HydroModel m, double arc, int stage, double bed) {
        if (coastal || end != INTO_CHANNEL && end != INTO_LAKE) return stage;
        return profile(m).sourceAt(arc, stage, bed, end);
    }
    /** Bank ceiling at the start of the reach (the node level may not stand above it: no step at the node). */
    double startCeiling() { return bankCeil[0]; }
    public double maxWidth() { double w = Math.max(w0, w1); return w * (1 + variation(w)) * spread; }
    public double[] xs() { return px.clone(); }
    public double[] zs() { return pz.clone(); }
    public int falls(HydroModel m) { return wet ? profile(m).fallArcs.length : 0; }
    public double[] fallPoint(HydroModel m, int i) { return pointAt(profile(m).fallArcs[i]); }
    /** Drop of a waterfall in the final water profile (lip level minus plunge-pool level). */
    public int fallHeight(HydroModel m, int i) {
        Profile p = profile(m);
        return p.fallTop[i] - p.poolLevel[i];
    }
    /** Whether a waterfall is a big one at the head of its gorge (HydroModel.bigFall). */
    public boolean bigFall(HydroModel m, int i) { Profile p = profile(m); return i < p.big.length && p.big[i]; }
    /** Width of the curtain of a waterfall (the channel at its lip). */
    public double fallWidth(HydroModel m, int i) { return width(profile(m).fallArcs[i]); }

    // ---------------------------------------------------------------- projection

    /** Nearest point of the centreline: {distance, arc length} and, when out has a third slot, the side arc: the arcs of
     * the segments within SIDE_BAND blocks of the nearest distance, blended. On the inner side of a bend the nearest
     * point jumps along the river, and the valley-side profile (floor, floodplain and slopes interpolated along the
     * reach) jumped with it - 29 blocks between two columns 119 blocks out (unit test valleyCarveEndsWithoutWalls). */
    void project(double x, double z, double[] out) {
        int ns = px.length - 1;
        double[] seg = out.length > 2 ? SEGMENTS.get() : null;
        if (seg != null && seg.length < 2 * ns) { seg = new double[2 * ns + 32]; SEGMENTS.set(seg); }
        double best = Double.MAX_VALUE, arc = 0;
        for (int i = 0; i < ns; i++) {
            double ax = px[i], az = pz[i], dx = px[i + 1] - ax, dz = pz[i + 1] - az;
            double ll = dx * dx + dz * dz, t = ll < 1e-12 ? 0 : ((x - ax) * dx + (z - az) * dz) / ll;
            t = t < 0 ? 0 : t > 1 ? 1 : t;
            double qx = ax + dx * t - x, qz = az + dz * t - z, d2 = qx * qx + qz * qz, a = s[i] + (s[i + 1] - s[i]) * t;
            if (seg != null) { seg[2 * i] = d2; seg[2 * i + 1] = a; }
            if (d2 < best) { best = d2; arc = a; }
        }
        double d = Math.sqrt(best);
        out[0] = d;
        out[1] = arc;
        // Beyond the influence radius the reach is no candidate (HydroField.evaluate): no side arc needed.
        if (seg == null || d > influence) { if (out.length > 2) out[2] = arc; return; }
        double lim = (d + SIDE_BAND) * (d + SIDE_BAND), sw = 0, sa = 0;
        for (int i = 0; i < ns; i++) {
            if (seg[2 * i] >= lim) continue;
            double u = (Math.sqrt(seg[2 * i]) - d) / SIDE_BAND, w = (1 - u) * (1 - u);
            sw += w; sa += w * seg[2 * i + 1];
        }
        out[2] = sw > 0 ? sa / sw : arc;
    }
    static final double SIDE_BAND = 8;
    private static final ThreadLocal<double[]> SEGMENTS = ThreadLocal.withInitial(() -> new double[128]);
    boolean inBox(int x, int z) { return x >= minX && x <= maxX && z >= minZ && z <= maxZ; }

    // ---------------------------------------------------------------- profile

    /** Water and bed along the reach at 1-block arc resolution, plus an optional plunge pool. */
    static final class Profile {
        final int[] water;      // top water block per arc block (wet reaches)
        final double[] bed;     // bed height per arc block
        double[] floor;         // smooth valley-floor reference (>= the water 8 blocks upstream)
        double[] ramp;          // continuous water progress (top - drop * terrain-weighted progress)
        /** Waterfalls: arc of each lip, plunge pool centre/radius/depth and the pool level below it; the direction of the
         * stream at the pool (unit vector downstream). */
        final double[] fallArcs, poolX, poolZ, poolR, poolDepth, poolUx, poolUz;
        final int[] poolLevel, fallTop;
        final int drop;
        /** Highest water block within REF_BACK blocks upstream (the level flowing water from a riffle can reach). */
        double[] hold;
        /** Per kept fall: a knickpoint (capped drop) rather than a cliff in the ground. */
        boolean[] knick = new boolean[0];
        /** Per kept fall: a big waterfall at the head of its gorge (HydroModel.bigFall). */
        boolean[] big = new boolean[0];
        Profile(int[] water, double[] bed, double[] fallArcs, double[] poolX, double[] poolZ, double[] poolR, double[] poolDepth,
                double[] poolUx, double[] poolUz, int[] poolLevel, int[] fallTop, int drop) {
            this.water = water; this.bed = bed; this.fallArcs = fallArcs;
            this.poolX = poolX; this.poolZ = poolZ; this.poolR = poolR; this.poolDepth = poolDepth; this.poolUx = poolUx; this.poolUz = poolUz;
            this.poolLevel = poolLevel; this.fallTop = fallTop; this.drop = drop;
        }
        Profile withFloor(double[] floor, double[] hold) {
            Profile p = new Profile(water, bed, fallArcs, poolX, poolZ, poolR, poolDepth, poolUx, poolUz, poolLevel, fallTop, drop);
            p.ramp = ramp; p.floor = floor; p.hold = hold; p.knick = knick; p.big = big;
            return p;
        }
        double holdAt(double arc) { return hold[Math.min(hold.length - 1, Math.max(0, (int) Math.floor(arc)))]; }
        boolean fall() { return fallArcs.length > 0; }
        /** Index of the plunge pool containing a column (below its lip, above the next lip, where the stream still stands
         * at the pool's level - the pool never runs out over a riffle below it), or -1. */
        int pool(double x, double z, double arc) {
            for (int i = 0; i < fallArcs.length; i++) {
                if (arc <= fallArcs[i] + 0.25 || (i + 1 < fallArcs.length && arc >= fallArcs[i + 1] - 0.5)) continue;
                // Beyond the farthest rim (1.25 radius, stretched downstream): no trigonometry for the columns far away.
                double dx = x - poolX[i], dz = z - poolZ[i], far = 1.25 * POOL_STRETCH * poolR[i];
                if (dx * dx + dz * dz >= far * far) continue;
                if (water.length > 0 && water[Math.min(water.length - 1, Math.max(0, (int) Math.floor(arc)))] < poolLevel[i]) continue;
                if (poolDistance(i, x, z) < 1) return i;
            }
            return -1;
        }
        /** Distance from the pool centre relative to its irregular rim (scoured bowls are not circles). The pool runs out
         * downstream: the deep scour under the lip and a longer tail - round pools strung on a stream read as saucers
         * (audit 01.12). */
        double poolDistance(int i, double x, double z) {
            double dx = x - poolX[i], dz = z - poolZ[i], th = Math.atan2(dz, dx), ph = poolX[i] * 0.37 + poolZ[i] * 0.61;
            double rim = poolR[i] * (1 + 0.16 * Math.sin(3 * th + ph) + 0.09 * Math.sin(5 * th + 2.3 * ph));
            return stretched(i, dx, dz) / rim;
        }
        /** Distance from the pool centre with the downstream half shortened by POOL_STRETCH. */
        double stretched(int i, double dx, double dz) {
            double along = dx * poolUx[i] + dz * poolUz[i], across = -dx * poolUz[i] + dz * poolUx[i];
            if (along > 0) along /= POOL_STRETCH;
            return Math.hypot(along, across);
        }
        int waterAt(double arc) { return water[Math.min(water.length - 1, Math.max(0, (int) Math.floor(arc)))]; }
        int sourceAt(double arc, int stage, double bed, int end) {
            // A reach may descend for many blocks before entering the
            // backwater. Preserve the last step and the receiving stage.
            if (end == INTO_LAKE && stage <= water[water.length - 1] + 1) return stage;
            int floor = (int) Math.ceil(bed);
            // A one-block riffle already cuts a notch for face connectivity.
            // Keep that notch, but let the upper block arrive by flow.
            if (floor == stage && waterAt(arc + 1) == stage - 1) return stage - 1;
            int lead = Math.clamp(stage - floor, 1, 3);
            int next = Math.max(floor, waterAt(arc + lead));
            return end == INTO_LAKE ? Math.max(water[water.length - 1] + 1, next) : next;
        }
        double floorAt(double arc) {
            double a = Math.max(0, Math.min(floor.length - 1, arc));
            int i = (int) Math.floor(a);
            if (i >= floor.length - 1) return floor[floor.length - 1];
            return floor[i] + (floor[i + 1] - floor[i]) * (a - i);
        }
        double bedAt(double arc) { return bed[Math.min(bed.length - 1, Math.max(0, (int) Math.floor(arc)))]; }
    }

    Profile profile(HydroModel m) {
        Profile p = profile;
        if (p != null) return p;
        if (wet) { Profile c = core(m); double[][] tail = upstreamTail(m); p = c.withFloor(envelope(c.water, c.ramp, tail), hold(c.water, tail)); }
        else p = dryProfile(m);
        profile = p;
        return p;
    }
    /** Water, ramp and falls (no valley-floor reference): depends on node levels and geometry only. */
    Profile core(HydroModel m) {
        Profile c = core;
        if (c != null) return c;
        c = wetCore(m);
        core = c;
        return c;
    }

    /** Wet reach downstream of this one (a channel continuation), or null. */
    HydroReach next(HydroModel m) {
        if (end != INTO_CHANNEL || m.channel(to) != 2) return null;
        HydroReach n = m.reach(to);
        return n != null && n.wet ? n : null;
    }
    /** Target level at the end of the reach: the receiving node, lake or sea - and never above the first water of
     * the next reach, whose first block can already sit on the floor of a receiving valley (confluence ceilings):
     * the drop then belongs to this reach (riffles or a fall), not to an unplanned step at the node. */
    private double endLevel(HydroModel m, boolean useNext) {
        double wf = m.water(from), wt;
        // Into a sink (a rift, a lava crater) from outside: the water keeps its level to the sink's edge and falls
        // there; a profile down to the rift floor carved a trench 40 blocks deep before the brink (seed 31337 X-7470
        // Z1400: water 51 beside ground 91).
        if (intoSink(m)) return wf;
        switch (end) {
            case INTO_CHANNEL -> {
                wt = m.channel(to) == 2 ? m.water(to) : wf;
                HydroReach next = useNext ? next(m) : null;
                if (next != null) wt = Math.min(wt, next.startLevel(m));
            }
            case INTO_LAKE -> {
                int junction = m.sharedPitLevel(this);
                double r = junction != HydroModel.NO_WATER ? junction : m.receivingLevel(from);
                wt = Double.isInfinite(r) ? wf : r;
            }
            case INTO_SEA -> wt = HydroModel.SEA_WATER;
            default -> wt = wf;
        }
        return Math.min(wt, wf);
    }
    /** First water block given the end target (the first step of the core profile loop). */
    private int firstWater(HydroModel m, double wf, int bottom, double extra0) {
        double ceiling = Math.min(bankCeil[0], extra0);
        boolean held = end == INTO_LAKE || end == INTO_SEA;
        int w = (int) Math.floor(wf + 1e-9);
        w = (int) Math.min(w, held ? Math.max(bottom, Math.floor(ceiling)) : Math.floor(ceiling));
        return Math.max(w, end == TERMINAL ? Integer.MIN_VALUE / 2 : bottom);
    }
    /** Arc where the reach enters a sink of the landforms (a rift, a lava crater), NaN until measured. */
    private volatile double sinkArc = Double.NaN;
    /** Arc where the reach enters a sink of the landforms: +infinity when it never does, 0 when it starts inside one.
     * Columns outside the sink see the reach only up to there (HydroField.evaluate): its drop into a rift is the rift's
     * own wall, not a valley carved beside the rift down to its floor - those valleys lay below the sea level, filled
     * with sea water and stood as half-moon walls of water against the dry rift (seed 31337 X-6980 Z1340). Measured
     * every SINK_STEP blocks along the centreline. */
    double sinkArc(HydroModel m) {
        double a = sinkArc;
        if (!Double.isNaN(a)) return a;
        a = Double.POSITIVE_INFINITY;
        for (double t = 0; t <= length; t += SINK_STEP) {
            double[] q = pointAt(t);
            if (m.inputs.sink((int) Math.floor(q[0]), (int) Math.floor(q[1]))) { a = t; break; }
        }
        if (a == Double.POSITIVE_INFINITY && length > 0) {
            double[] q = pointAt(length);
            if (m.inputs.sink((int) Math.floor(q[0]), (int) Math.floor(q[1]))) a = length;
        }
        sinkArc = a;
        return a;
    }
    static final double SINK_STEP = 2;
    /** Plunge pool at the foot of the wall where the reach falls into a sink: {x, z, radius, water level}, an empty
     * array when there is none, null until measured. */
    // A spill follows the thalweg across the wall to its receiving reach. The
    // profile is sampled from uncarved terrain, never by recursive field queries.
    record Spill(double start, double stop, int[] stages, double halfWidth,
                 int footX, int footZ, int stage, int radius, double[] scour) {
        /** The jet flares below the brink and loses its cutting force in the pool. */
        double impact(int brink, double ground) {
            return HydroClimate.smooth(6, 24, (double) brink - stage)
                    * HydroClimate.smooth(1, 6, brink - ground)
                    * HydroClimate.smooth(1, 4, ground - stage);
        }
        int level(double arc) {
            double u = (arc - start) / Math.max(1.e-6, stop - start);
            return stages[(int) Math.round(Math.clamp(u, 0., 1.) * (stages.length - 1))];
        }
        double depth(int x, int z) {
            int dx = x - footX, dz = z - footZ;
            return Math.abs(dx) <= radius && Math.abs(dz) <= radius
                    ? scour[(dz + radius) * (2 * radius + 1) + dx + radius] : 0.;
        }
    }

    private static final double[] NO_POOL = new double[0];
    private static final Spill NO_SPILL = new Spill(0,0,new int[0],0,0,0,0,0,new double[0]);
    private volatile Spill spill;

    Spill spill(HydroModel m) {
        Spill s = spill;
        if (s == null) spill = s = planSpill(m);
        return s == NO_SPILL ? null : s;
    }

    private Spill planSpill(HydroModel m) {
        double sa = sinkArc(m);
        if (!wet || !intoSink(m) || !Double.isFinite(sa) || length < 1) return NO_SPILL;
        double start = Math.max(0, sa - SINK_STEP);
        int n = Math.max(1, (int) Math.ceil(length - start));
        int[] levels = new int[n + 1];
        HydroReach receiver = next(m);
        int exit = receiver != null && receiver.fromSink(m) ? receiver.waterLevel(m, 0) : HydroModel.NO_WATER;
        int lip = waterLevel(m, start);
        if (lip == HydroModel.NO_WATER) return NO_SPILL;
        double half = Math.clamp(width(start) * .46, 1.24, 5.);
        int steepest = 0, landing = n;
        double[] h = new double[n + 1];
        for (int i = 0; i <= n; i++) {
            double[] p = pointAt(start + (length - start) * i / n);
            h[i] = m.terrain.at(p[0], p[1]);
            int surface = (int) Math.floor(h[i] - .65);
            int last = i == 0 ? lip : levels[i-1];
            levels[i] = Math.min(last, Math.max(exit, surface));
            if (i > 0 && last - levels[i] > steepest) {
                steepest = last - levels[i];
                landing = i;
            }
        }
        if (exit != HydroModel.NO_WATER) levels[n] = Math.min(levels[n], exit);
        // Follow the jet past the steep face until the first bench. The footprint
        // grows through reachable floor cells only, never across a rib or lip.
        while (landing < n && h[landing] - h[landing + 1] > .55) landing++;
        double[] p = pointAt(start + (length - start) * landing / n);
        int x = (int)Math.round(p[0]), z = (int)Math.round(p[1]);
        int level = levels[landing];
        // An open bench cannot impound a second, perched pond. If the
        // receiver is close enough for the scour to reach it, grade the
        // plunge pool to that outlet, without carving through a high sill.
        if (exit != HydroModel.NO_WATER && level > exit && h[landing] - exit <= 3.2) {
            level = exit;
            for (int i = landing; i <= n; i++) levels[i] = Math.min(levels[i], level);
        }
        int radius = (int) Math.ceil(Math.clamp(half + Math.sqrt(Math.max(0, lip - level)) * .65, 2., 9.));
        int side = 2 * radius + 1;
        double[] depth = new double[side * side];
        int[] fifo = new int[depth.length];
        int count = 1;
        fifo[0] = radius * side + radius;
        boolean[] seen = new boolean[depth.length];
        seen[fifo[0]] = true;
        int[] steps = {1, -1, side, -side};
        double energy = HydroClimate.smooth(6, 24, (double) lip - level);
        // A high fall widens the apron within the receiving basin. Keep the
        // four-block high bank intact even at the largest drop.
        double rim = 3.2 + .8 * energy;
        for (int i = 0; i < count; i++) {
            int cell = fifo[i], dx = cell % side - radius, dz = cell / side - radius;
            double u = Math.hypot(dx, dz) / radius;
            if (u >= 1 || !m.inputs.sink(x + dx, z + dz)) continue;
            double above = m.terrain.at(x + dx, z + dz) - level;
            if (above < -.45 || above >= rim || steepest < 1) continue;
            double weight = (1 - HydroClimate.smooth(.23 + .20 * energy, 1., u))
                    * (1 - HydroClimate.smooth(rim - 2, rim, above));
            depth[cell] = weight * Math.min(4.5, Math.max(0., above) + .75 + .23 * radius);
            // Dry rim cells may be weathered but cannot conduct water
            // into a detached patch on the opposite side.
            if (depth[cell] < above) continue;
            for (int step : steps) if (!seen[cell + step]) {
                seen[cell + step] = true;
                fifo[count++] = cell + step;
            }
        }
        return new Spill(start, length, levels, half, x, z, level, radius, depth);
    }

    private volatile int sinkNodes = -1;
    private int sinkNodes(HydroModel m) {
        int v = sinkNodes;
        if (v >= 0) return v;
        v = 0;
        if (from != HydroModel.NONE && m.inputs.sink(m.x(from), m.z(from))) v |= 1;
        if (to != HydroModel.NONE && m.inputs.sink(m.x(to), m.z(to))) v |= 2;
        sinkNodes = v;
        return v;
    }
    /** A reach of a sink's own drainage (its upstream node lies in the sink): seen only from inside the sink. */
    boolean fromSink(HydroModel m) { return (sinkNodes(m) & 1) != 0; }
    /** A reach from outside into a sink. */
    boolean intoSink(HydroModel m) { return sinkNodes(m) == 2; }
    private volatile boolean startKnown;
    private volatile int start;
    /** First water block of this wet reach without building its profile. Computed iteratively from the far end of
     * the chain of unknown starts downstream (no recursion along a river, whatever its length). */
    int startLevel(HydroModel m) {
        if (startKnown) return start;
        java.util.ArrayList<HydroReach> chain = new java.util.ArrayList<>();
        java.util.HashSet<HydroReach> seen = new java.util.HashSet<>();
        boolean cycle = false;
        for (HydroReach cur = this; cur != null && !cur.startKnown; cur = cur.next(m)) {
            if (!seen.add(cur)) { cycle = true; break; } // defensive: the flow graph has no cycles
            chain.add(cur);
        }
        for (int i = chain.size() - 1; i >= 0; i--) chain.get(i).computeStart(m, !(cycle && i == chain.size() - 1));
        return start;
    }
    private void computeStart(HydroModel m, boolean useNext) {
        if (startKnown) return;
        double wf = m.water(from), wt = endLevel(m, useNext);
        int bottom = (int) Math.floor(wt);
        start = firstWater(m, wf, bottom, neighbourCeilings(m, bottom)[0]);
        startKnown = true;
    }

    private double shoulderLimit(HydroModel m, double arc) {
        double[] a = pointAt(Math.max(0, arc - 1)), b = pointAt(Math.min(length, arc + 1));
        double[] center = pointAt(arc);
        double dx = b[0] - a[0], dz = b[1] - a[1];
        double reach = (.5 * width(arc) + 1.3) / Math.max(.001, Math.hypot(dx, dz));
        double left = m.terrain.at(center[0] + dz * reach, center[1] - dx * reach);
        double right = m.terrain.at(center[0] - dz * reach, center[1] + dx * reach);
        return Math.min(left, right) - .35;
    }

    private Profile wetCore(HydroModel m) {
        double wf = m.water(from), wt = endLevel(m, true);
        int top = (int) Math.floor(wf), bottom = (int) Math.floor(wt);
        int blocks = (int) Math.ceil(length) + 1;
        int k = top - bottom;
        // Terrain-weighted progress of the drop along the reach: riffles where the ground descends most, or a
        // single fall where the ground has a cliff that can take most of the drop.
        double[] cumDrop = new double[center.length];
        double totalDrop = 0;
        for (int i = 1; i < center.length; i++) { totalDrop += Math.max(0, center[i - 1] - center[i]); cumDrop[i] = totalDrop; }
        double[] fallArcs = new double[0], fallDrop = new double[0];
        boolean[] fallKnick = new boolean[0];
        double[][] faceWindows = null;
        double drop = wf - wt;
        double[] extra = neighbourCeilings(m, bottom);
        // A big waterfall (HydroModel.bigFall): the river below runs in its gorge, so this reach loses at least the fall's
        // height; it keeps its level on the cap rock up to the lip and falls there as one curtain into the plunge pool.
        double perched = -1;
        if (big > 0 && k >= HydroModel.BIG_APPLY) {
            perched = bigLip(top, extra);
            fallArcs = new double[]{perched}; fallDrop = new double[]{Math.min(drop, big)}; fallKnick = new boolean[1];
        }
        // Rift reaches already follow a resolved rock face. Adding another
        // synthetic knickpoint here doubles the drop and excavates a hanging pool.
        else if (k >= 3 && !fromSink(m)) {
            int bi = -1, bj = -1; double bestDrop = 0;
            for (int i = 0; i < center.length; i++) for (int j = i + 1; j < center.length && s[j] - s[i] <= 6; j++) {
                double d = center[i] - center[j];
                if (d > bestDrop) { bestDrop = d; bi = i; bj = j; }
            }
            double[][] faces;
            // A cliff in the ground takes the whole drop (the ground below it is already low).
            if (bestDrop >= 3 && bestDrop >= 0.6 * k) { fallArcs = new double[]{(s[bi] + s[bj]) / 2}; fallDrop = new double[]{drop}; fallKnick = new boolean[1]; }
            else if (k >= FACE_MIN && (faces = steepFaces(drop, reachable(extra))).length > 0) {
                // Steep faces (user 26.11, "I did not notice big waterfalls"): where the ground under the channel falls at
                // least FACE_SLOPE blocks per block over up to FACE_SPAN blocks, the stream leaves the top of the face as
                // one waterfall taking the drop of the face; the water below it runs in a short gorge down the face.
                // Before, a mountain stream losing 25-54 blocks on a 30-50-block reach ran down the face as riffles
                // (no cliff within 6 blocks), and a knickpoint took at most 3 + width blocks: 0 falls of 12+ blocks
                // among 180 such reaches (seed 31337, 6 x 6 km). The lip sits at the top of the face: below it the ground
                // is lower than the water above it, so a lip further down would be a level standing above its banks.
                fallArcs = new double[faces.length]; fallDrop = new double[faces.length]; fallKnick = new boolean[faces.length];
                for (int f = 0; f < faces.length; f++) { fallArcs[f] = faces[f][0]; fallDrop[f] = faces[f][1]; }
                faceWindows = faces;
            }
            else {
                // Knickpoint on a resistant rock step early in the reach. It takes at most KNICK_BASE + KNICK_WIDTH x
                // width blocks of the drop; the rest runs as riffles along the ground below it, so the river below
                // runs in a gorge a fall-height deep. An uncapped step took all of it: a creek 2.4 wide fell 35 blocks
                // into a pit 40 blocks deep in a slope with no cliff (seed 42 X254 Z-1566).
                long hsh = HydroModel.hash(m.seed ^ 0x4B1C, HydroModel.ni(from), HydroModel.nj(from));
                double u1 = (hsh >>> 11) * 0x1.0p-53, u2 = ((hsh * 0x9E3779B97F4A7C15L) >>> 11) * 0x1.0p-53;
                if (u1 < knickChance(m.setting(from)) * Math.min(1, (k - 2) / 3.0)) {
                    double cap = KNICK_BASE + KNICK_WIDTH * Math.max(w0, w1);
                    if (k >= 10 && u2 < 0.5) {
                        fallArcs = new double[]{length * (0.15 + 0.12 * u2 * 2), length * (0.50 + 0.15 * u2 * 2)};
                        double each = Math.min(cap, drop / 2);
                        fallDrop = new double[]{each, each};
                        fallKnick = new boolean[]{true, true};
                    } else {
                        fallArcs = new double[]{length * (0.15 + 0.25 * u2)};
                        fallDrop = new double[]{Math.min(cap, drop)};
                        fallKnick = new boolean[]{true};
                    }
                }
            }
        }
        if (headRun > 0 && fallArcs.length > 0) {
            // A spring runs as a stream before it can fall: the water of a 17-block icefall appeared from nothing at its
            // lip, 5 blocks below the spring (seed -5441904519500523874 X2092 Z-1590). That drop runs as riffles; the falls
            // farther down a mountain spring's first reach stay (28 of 39 on that seed, 4 x 4 km).
            int keep = 0;
            for (int f = 0; f < fallArcs.length; f++) {
                if (fallArcs[f] < HEAD_FALL_MIN) continue;
                fallArcs[keep] = fallArcs[f]; fallDrop[keep] = fallDrop[f]; fallKnick[keep] = fallKnick[f];
                if (faceWindows != null) faceWindows[keep] = faceWindows[f];
                keep++;
            }
            fallArcs = java.util.Arrays.copyOf(fallArcs, keep); fallDrop = java.util.Arrays.copyOf(fallDrop, keep);
            fallKnick = java.util.Arrays.copyOf(fallKnick, keep);
            if (faceWindows != null) faceWindows = keep == 0 ? null : java.util.Arrays.copyOf(faceWindows, keep);
        }
        boolean fall = fallArcs.length > 0;
        double planned = 0;
        for (double d : fallDrop) planned += d;
        double rest = Math.max(0, drop - planned);
        if (faceWindows != null) {
            // The drop left to riffles runs where the ground descends outside the faces (they took theirs).
            totalDrop = 0;
            for (int i = 1; i < center.length; i++) {
                double mid = (s[i - 1] + s[i]) / 2;
                boolean inFace = false;
                for (double[] fw : faceWindows) inFace |= mid >= fw[2] && mid <= fw[3];
                if (!inFace) totalDrop += Math.max(0, center[i - 1] - center[i]);
                cumDrop[i] = totalDrop;
            }
        }
        // Continuous ramp from the exact upstream level to the exact downstream level; the water is its floor,
        // so riffles fall where the ramp crosses whole levels and the water never stands above the ramp. The drop not
        // taken by falls is spread by the terrain-weighted progress.
        double[] ramp = new double[blocks];
        // Above a big waterfall the river holds its level on the cap rock: the drop the fall does not take runs as riffles
        // below the lip only.
        double lipProg = perched < 0 ? 0 : progress(cumDrop, totalDrop, perched);
        for (int b = 0; b < blocks; b++) {
            double arc = Math.min(length, b), prog = progress(cumDrop, totalDrop, arc);
            if (perched >= 0) {
                if (arc < perched) prog = 0;
                else if (1 - lipProg < 1e-6) prog = (arc - perched) / Math.max(1e-6, length - perched);
                else prog = (prog - lipProg) / (1 - lipProg);
            }
            double r = wf - rest * prog;
            for (int f = 0; f < fallArcs.length; f++) if (arc >= fallArcs[f]) r -= fallDrop[f];
            // Bunch the little steps of narrow torrents at resistant beds. Only advance
            // a fraction of the natural descent. Bank ceilings, falls and endpoints still win.
            if (!fall && end == INTO_CHANNEL && wet && w0 < 6 && drop >= 4 && length > 8) {
                double rough = HydroClimate.smooth(.09, .32, drop / length)
                        * (1 - HydroClimate.smooth(3.5, 6, w0));
                r -= rough * Math.sin(Math.PI * arc / length) * (.82 + .78 * noise1(arc / 4.5 + 50));
            }
            if (fromSink(m)) {
                // Use the bed of the gully itself. The running minimum and
                // shoulder checks below still enforce downhill flow.
                double[] p = pointAt(arc);
                r = Math.min(wf, m.terrain.at(p[0], p[1]) - .65);
            }
            ramp[b] = r;
        }
        int[] water = new int[blocks];
        double[] bed = new double[blocks];
        double ceiling = Double.POSITIVE_INFINITY;
        // Receiving lakes and the sea hold the level up (backwater); a terminal reach may sink freely.
        boolean held = end == INTO_LAKE || end == INTO_SEA;
        int floorLevel = end == TERMINAL ? Integer.MIN_VALUE / 2 : bottom;
        int sample = 0;
        boolean canyon = fromSink(m);
        for (int b = 0; b < blocks; b++) {
            double arc = Math.min(length, b);
            while (sample < s.length && s[sample] <= arc + 1e-9) { ceiling = Math.min(ceiling, Math.min(bankCeil[sample], extra[sample])); sample++; }
            // The coarse samples can straddle the foot of a cliff. Observe both
            // actual shoulders before retaining a level across that drop.
            if (canyon) ceiling = Math.min(ceiling, shoulderLimit(m, arc));
            int w = (int) Math.floor(ramp[b] + 1e-9);
            w = (int) Math.min(w, held ? Math.max(bottom, Math.floor(ceiling)) : Math.floor(ceiling));
            w = Math.max(w, floorLevel);
            if (b > 0) w = Math.min(w, water[b - 1]);
            water[b] = w;
            bed[b] = w - depth(arc);
        }
        // Falls are kept only where the final water (after bank and confluence ceilings) still drops at the lip; the
        // plunge pool is sized from that real drop.
        int nf = 0;
        double[] keptArcs = new double[fallArcs.length];
        int[] tops = new int[fallArcs.length], lows = new int[fallArcs.length];
        boolean[] keptKnick = new boolean[fallArcs.length];
        for (int f = 0; f < fallArcs.length; f++) {
            double arc = fallArcs[f];
            int lip = (int) Math.ceil(arc);
            int above = water[Math.max(0, Math.min(blocks - 1, lip - 1))], below = water[Math.min(blocks - 1, lip + 1)];
            if (above - below < MIN_FALL) continue;
            keptArcs[nf] = arc; tops[nf] = above; lows[nf] = below; keptKnick[nf] = fallKnick[f]; nf++;
        }
        double[] arcs = java.util.Arrays.copyOf(keptArcs, nf);
        double[] poolX = new double[nf], poolZ = new double[nf], poolR = new double[nf], poolDepth = new double[nf];
        double[] poolUx = new double[nf], poolUz = new double[nf];
        int[] poolLevel = java.util.Arrays.copyOf(lows, nf), fallTop = java.util.Arrays.copyOf(tops, nf);
        // The scour of a plunge pool grows with the discharge of the jet much more than with the drop (Veronese: depth ~
        // H^0.23 q^0.54): the drop term is scaled by the stream's size, full from a channel of POOL_FULL_WIDTH blocks.
        // A thin mountain stream falling 30 blocks dug a round pool 16 blocks across (audit 29.11, seed 314159265
        // jagged peaks); it now digs one of about 9, a river the same as before.
        double jet = Math.min(1, Math.sqrt(maxWidth() / POOL_FULL_WIDTH));
        boolean[] keptBig = new boolean[nf];
        for (int f = 0; f < nf; f++) {
            int height = fallTop[f] - poolLevel[f];
            keptBig[f] = perched >= 0 && arcs[f] == perched;
            if (keptBig[f]) {
                // The pool of a big waterfall: as wide as its curtain and deeper (a river's plunge pool, a small lake).
                double lipW = width(arcs[f]);
                poolR[f] = bigPoolRadius(lipW, height);
                poolDepth[f] = HydroClimate.clamp(2 + height / 4.0 + lipW / 8, 3, BIG_POOL_DEPTH);
            } else {
                poolR[f] = Math.min(10, Math.max(3, maxWidth() / 2 + 2 + jet * height / 6.0));
                poolDepth[f] = Math.min(7, Math.max(2, 2 + jet * height / 4.0));
            }
            // A short torrent may still descend through the footprint of its own plunge pool.
            // Use the outlet as the level control. Keep the jet's original scour radius/depth
            // and the uncut valley reference; never raise a downstream column.
            if (!keptBig[f] && !coastal && !canyon && end == INTO_CHANNEL
                    && height >= 3 && maxWidth() <= POOL_FULL_WIDTH && poolLevel[f] > HydroModel.SEA_WATER + 8) {
                // A second waterfall does not pin the first bowl. Leave the
                // next crest and the samples defining its head untouched.
                int stop = f + 1 < nf ? (int) Math.ceil(arcs[f + 1]) - 1 : water.length;
                poolLevel[f] = alignPlungeOutlet(water, bed, (int) Math.ceil(arcs[f]), poolR[f], stop);
            }
            // The rim is irregular (down to 0.75 of the radius): the centre sits closer than the smallest rim, so the
            // pool always reaches the lip - no wall left between the lip and the pool for the falling water to spill
            // around (seed 42 gorge after the alpine streams of audit 23.11 B-6).
            double arc = Math.min(length, arcs[f] + 0.72 * poolR[f] - 1);
            double[] at = pointAt(arc); poolX[f] = at[0]; poolZ[f] = at[1];
            double[] a = pointAt(Math.max(0, arc - 2)), b = pointAt(Math.min(length, arc + 2));
            double ux = b[0] - a[0], uz = b[1] - a[1], ul = Math.hypot(ux, uz);
            if (ul < 1e-6) { ux = 1; uz = 0; ul = 1; }
            poolUx[f] = ux / ul; poolUz[f] = uz / ul;
        }
        Profile result = new Profile(water, bed, arcs, poolX, poolZ, poolR, poolDepth, poolUx, poolUz, poolLevel, fallTop, k);
        result.ramp = ramp; result.knick = java.util.Arrays.copyOf(keptKnick, nf); result.big = keptBig;
        return result;
    }

    /** A run of three equal samples inside or just beyond the bowl confirms the receiving
     * channel. Only absorb unit steps into the existing fall. A second drop, a persistent
     * descent, or a reach boundary is a separate hydraulic control. */
    static int alignPlungeOutlet(int[] water, double[] bed, int lip, double radius) {
        return alignPlungeOutlet(water, bed, lip, radius, water.length);
    }
    static int alignPlungeOutlet(int[] water, double[] bed, int lip, double radius, int stop) {
        int first = Math.min(water.length - 1, lip + 1);
        int level = water[first];
        int last = Math.min(stop - 3, lip + (int) Math.floor(POOL_STRETCH * radius));
        if (lip <= 0 || first > last || water[lip] > level + 1) return level;
        for (int i = first + 1; i <= last; i++) {
            int outlet = water[i];
            if (water[i - 1] - outlet > 1 || outlet > water[i - 1]) return level;
            if (outlet == level || water[i + 1] != outlet || water[i + 2] != outlet) continue;
            // Either one excess block at the outlet, or a continuous staircase. Preserve
            // distinct ledges separated by level runs.
            if (level - outlet > 1 && level - outlet != i - first) return level;
            for (int j = lip; j < i; j++) {
                bed[j] -= water[j] - outlet;
                water[j] = outlet;
            }
            return outlet;
        }
        return level;
    }
    /** Terrain-weighted progress of the drop at an arc: the share of the ground's descent along the centreline up to it
     * (linear when the ground does not descend). */
    private double progress(double[] cumDrop, double totalDrop, double arc) {
        if (totalDrop < 1e-6) return arc / length;
        int i = 1;
        while (i < s.length - 1 && s[i] < arc) i++;
        double f = s[i] - s[i - 1] < 1e-9 ? 1 : (arc - s[i - 1]) / (s[i] - s[i - 1]);
        return (cumDrop[i - 1] + (cumDrop[i] - cumDrop[i - 1]) * Math.max(0, Math.min(1, f))) / totalDrop;
    }
    /** Lip of a big waterfall: the farthest arc up to spreadEnd at which the banks (the running minimum of the bank and
     * confluence ceilings) still hold the water within LIP_LOSS blocks of the upstream level - it may come down a riffle
     * or two on the cap rock, as the banks fall with the ground, and drops the rest in one fall at the lip; at least a
     * block into the reach. */
    private double bigLip(int top, double[] extra) {
        double run = Double.POSITIVE_INFINITY, limit = length;
        for (int i = 0; i < s.length; i++) {
            run = Math.min(run, Math.min(bankCeil[i], extra[i]));
            if (Math.floor(run) < top - LIP_LOSS) { limit = s[i]; break; }
        }
        return Math.max(Math.min(1, length / 2), Math.min(spreadEnd, limit - 1.5));
    }
    static final double BIG_POOL_DEPTH = 9;
    static final int LIP_LOSS = 2;
    /** Highest ground the water can follow along the centreline: the natural ground, but never more than a block over
     * the lowest bank or neighbour ceiling met so far (the water profile never rises above that running minimum).
     * A face of the natural ground below a receiving valley's carved side is no face for the water: the stream runs
     * down that side in steps (seed 31337 X1666 Z-548: a 39-block face, the water held 28 blocks lower from the start). */
    double[] reachable(double[] extra) {
        double[] g = new double[center.length];
        double run = Double.POSITIVE_INFINITY;
        for (int i = 0; i < center.length; i++) {
            run = Math.min(run, Math.min(bankCeil[i], extra[i]));
            g[i] = Math.min(center[i], run + 1);
        }
        return g;
    }
    /** Steep faces of the ground along the centreline, greedily by drop: {lip arc, fall drop, face top arc, face
     * bottom arc}, sorted by arc. A face falls at least FACE_SLOPE blocks per block over at most FACE_SPAN blocks
     * and at least FACE_MIN blocks; its lip is the top of the face (flat ground above it is trimmed off, so the
     * water never drops on the flat before the face), at least FACE_EDGE blocks from the start of the reach. The
     * falls together take at most the drop of the reach. */
    double[][] steepFaces(double drop, double[] ground) {
        int n = ground.length;
        boolean[] used = new boolean[n];
        java.util.ArrayList<double[]> out = new java.util.ArrayList<>();
        double remaining = drop;
        for (int f = 0; f < FACE_MAX && remaining >= FACE_MIN; f++) {
            int bi = -1, bj = -1; double bd = 0;
            for (int i = 0; i < n; i++) {
                if (s[i] < FACE_EDGE || used[i]) continue;
                for (int j = i + 1; j < n && s[j] - s[i] <= FACE_SPAN; j++) {
                    if (used[j]) break;
                    double d = ground[i] - ground[j];
                    if (d >= FACE_MIN && d >= FACE_SLOPE * (s[j] - s[i]) && d > bd) { bd = d; bi = i; bj = j; }
                }
            }
            if (bi < 0) break;
            // The face proper: no flat run at its top or bottom.
            while (bi + 1 < bj && ground[bi] - ground[bi + 1] < 0.5 * FACE_SLOPE * (s[bi + 1] - s[bi])) bi++;
            while (bj - 1 > bi && ground[bj - 1] - ground[bj] < 0.5 * FACE_SLOPE * (s[bj] - s[bj - 1])) bj--;
            double d = Math.min(remaining, ground[bi] - ground[bj]);
            for (int q = 0; q < n; q++) if (s[q] >= s[bi] - FACE_GAP && s[q] <= s[bj] + FACE_GAP) used[q] = true;
            if (d < FACE_MIN) continue;
            out.add(new double[]{Math.min(length - 1, s[bi] + 1), d, s[bi], s[bj]});
            remaining -= d;
        }
        out.sort((a, b) -> Double.compare(a[0], b[0]));
        return out.toArray(new double[0][]);
    }
    /** Steep faces: at least FACE_MIN blocks at FACE_SLOPE blocks per block or steeper over at most FACE_SPAN
     * blocks of channel; up to FACE_MAX per reach, FACE_GAP blocks apart. */
    static final double FACE_MIN = 10, FACE_SLOPE = 1.0, FACE_SPAN = 20, FACE_EDGE = 2, FACE_GAP = 8;
    static final int FACE_MAX = 3;
    /** Smallest drop (blocks) kept as a waterfall with a plunge pool; smaller steps are riffles. */
    static final int MIN_FALL = 2;
    /** Largest knickpoint fall: KNICK_BASE + KNICK_WIDTH blocks per block of channel width (6 for a creek, 13 for a
     * river 10 wide). Cliffs in the ground keep their full height. */
    static final double KNICK_BASE = 3, KNICK_WIDTH = 1.0;

    /** Last REF_BACK values {water, ramp} of the main upstream reach (continuity of the valley floor at the node). */
    private double[][] upstreamTail(HydroModel m) {
        long md = m.mainDonor(from);
        if (md == HydroModel.NONE || m.channel(md) != 2) {
            // A river leaving a lake through its outlet channel: its first banks follow the outlet's water.
            HydroOutlet o = m.outletInto(from);
            return o != null ? o.tail() : null;
        }
        HydroReach up = m.reach(md);
        if (up == null || !up.wet || up.to != from) return null;
        // Never propagate high cliff-top water/hold levels across a rift drop into the gorge floor reach.
        if (fromSink(m) && up.intoSink(m)) return null;
        Profile p = up.core(m);
        int back = (int) REF_BACK;
        double[][] tail = new double[2][back];
        for (int i = 0; i < back; i++) {
            int at = Math.max(0, p.water.length - back + i);
            tail[0][i] = p.water[at];
            tail[1][i] = p.ramp != null ? p.ramp[at] : p.water[at];
        }
        return tail;
    }

    /** Smooth, continuous, non-increasing valley-floor reference through the upper corners of the water steps
     * delayed by REF_BACK blocks: never below the water within the last 8 blocks upstream (flowing water from a
     * riffle stays inside the banks), but the floodplain does not terrace with every riffle. */
    static double[] envelope(int[] water, double[] ramp, double[][] tail) {
        int n = water.length, back = (int) REF_BACK;
        double[] e = new double[n];
        for (int b = 0; b < n; b++) {
            int ref = b - back >= 0 ? water[b - back] : tail != null ? (int) Math.max(water[0], tail[0][b]) : water[0];
            double r = b - back >= 0 ? ramp[b - back] : tail != null ? Math.max(ramp[0], tail[1][b]) : ramp[0];
            // The water is the floor of the ramp, so the delayed ramp is never below the water within the last
            // REF_BACK blocks; it is continuous across nodes (the floodplain follows the valley slope).
            e[b] = Math.max(ref, r + 0.1);
        }
        // Below a fall the floor comes down at most FLOOR_FALL blocks per block of channel. Delayed by REF_BACK, a fall of
        // 22 blocks dropped the whole valley floor beside the stream at once, 8 blocks below the lip where the stream
        // itself ran level: a dry cliff 11-18 blocks high between two columns of the valley side, the flat floor below
        // it cut 20-28 blocks into the mountain flank (OpenAI random6 audit 26.11: seed 1243023250 X-842 Z-874, Y216 next
        // to Y198). The floor only rises by this: the inner gorge (SIDE_ABOVE, NOTCH) carves the walls beside the water.
        for (int b = 1; b < n; b++) e[b] = Math.max(e[b], e[b - 1] - FLOOR_FALL);
        return e;
    }
    /** Steepest descent of the valley floor reference along the channel (blocks per block). */
    static final double FLOOR_FALL = 1.0;
    /** The water block REF_BACK blocks upstream (the upstream reach's tail over the first blocks): the lowest bank top
     * that still holds the flowing water of a riffle step. */
    static double[] hold(int[] water, double[][] tail) {
        int n = water.length, back = (int) REF_BACK;
        double[] h = new double[n];
        for (int b = 0; b < n; b++) h[b] = b - back >= 0 ? water[b - back] : tail != null ? Math.max(water[0], tail[0][b]) : water[0];
        return h;
    }

    /** Ceilings from the receiving river at a confluence (the downstream reach and larger sibling tributaries):
     * where this reach's bank would lie on the receiving valley floor or in its channel, the water has to be
     * down at the receiving level already - the drop happens at the valley edge (cascade or hanging falls). */
    private double[] neighbourCeilings(HydroModel m, int bottom) {
        double[] out = new double[px.length];
        java.util.Arrays.fill(out, Double.POSITIVE_INFINITY);
        if (end != INTO_CHANNEL || m.channel(to) != 2 || intoSink(m)) return out;
        java.util.ArrayList<HydroReach> receivers = new java.util.ArrayList<>();
        HydroReach downstream = m.reach(to);
        if (downstream != null && downstream.wet) receivers.add(downstream);
        double myArea = m.area(from);
        for (long sib : m.wetSiblings(to, from)) {
            HydroReach r = m.reach(sib);
            if (r == null || !r.wet) continue;
            double sa = m.area(sib);
            // Strict total order on siblings at the same confluence node: guarantees an acyclic DAG when reading a
            // higher-priority sibling's actual water profile along its uphill length (iter53 A-5).
            if (sa > myArea || (sa == myArea && sib < from)) receivers.add(r);
        }
        if (receivers.isEmpty()) return out;
        double[] pr = new double[2];
        for (int i = 0; i < px.length; i++) {
            double tx = px[Math.min(px.length - 1, i + 1)] - px[Math.max(0, i - 1)], tz = pz[Math.min(px.length - 1, i + 1)] - pz[Math.max(0, i - 1)];
            double tl = Math.max(1e-9, Math.hypot(tx, tz)), nx = -tz / tl, nz = tx / tl;
            double half = width(s[i]) / 2 + BANK_OFFSET;
            for (int side = -1; side <= 1; side += 2) {
                double bx = px[i] + side * nx * half, bz = pz[i] + side * nz * half;
                for (HydroReach q : receivers) {
                    if (bx < q.minX || bx > q.maxX || bz < q.minZ || bz > q.maxZ) continue;
                    q.project(bx, bz, pr);
                    // The part of a receiver inside a sink (a rift floor) carves nothing outside it (HydroField.evaluate).
                    if (pr[1] >= q.sinkArc(m) && !m.inputs.sink((int) Math.floor(bx), (int) Math.floor(bz))) continue;
                    // For the downstream reach (q.from == to), the water starts at bottom and falls away. For an uphill
                    // sibling reach (q.to == to), its valley floor at arc pr[1] stands at q's own water level there, NOT
                    // at bottom 30-50 blocks downhill (iter53 A-5, seed 374819264051 X1925 Z597: dragged an adjacent alpine
                    // stream 65 blocks underground into a 76-block vertical slot canyon).
                    double qLevel = q.to == to ? Math.max(bottom, q.core(m).waterAt(pr[1])) : bottom;
                    double qHalf = q.width(pr[1]) / 2, xb = pr[0] - qHalf, c;
                    if (xb <= 0) c = qLevel;
                    else {
                        double qfp = q.floodplainAt(pr[1]), qb = q.bankAt(pr[1]);
                        double zq = xb <= qfp ? qLevel + Math.min(0.4 + 1.6 * xb, qb + 0.4) : qLevel + qb + 0.4 + q.riseAt(pr[1], xb - qfp);
                        c = zq - 1 - 1e-6;
                    }
                    // On the floor of a rift, the far bank is cut only where
                    // the other channel actually fits. Its extrapolated floodplain
                    // cannot set the stage halfway up an unrelated wall.
                    if (xb > 0 && fromSink(m) && q.fromSink(m)) {
                        double shoulder = m.terrain.at(bx, bz) - 1;
                        c += HydroClimate.smooth(0, 3, xb) * Math.max(0, shoulder - c);
                    }
                    out[i] = Math.min(out[i], Math.max(bottom, c));
                }
            }
        }
        return out;
    }

    private Profile dryProfile(HydroModel m) {
        double b0 = m.dryBed(from), b1;
        if (end == INTO_CHANNEL && m.channel(to) == 1) b1 = m.dryBed(to);
        else if (end == INTO_CHANNEL && m.channel(to) == 2) b1 = m.water(to) - HydroClimate.depth(m.depthK(to), m.flow(to));
        else b1 = b0 - 1;
        // A dry wash into a sink keeps its level to the sink's edge, as the water of a wet one does (endLevel): its bed
        // went down to the rift floor before the brink and cut the ground beside the rift below the sea level, where
        // the native fill stood as sea water at Y62 over the dry rift (seed 1243023250 X10958 Z2580: ground 92 cut to
        // 61, X407 Z-9807: 114 to 63).
        if (intoSink(m)) b1 = b0 - 1;
        b1 = Math.min(b0, b1);
        int blocks = (int) Math.ceil(length) + 1;
        double[] bed = new double[blocks];
        for (int b = 0; b < blocks; b++) bed[b] = b0 + (b1 - b0) * Math.min(1, b / length);
        return new Profile(new int[blocks], bed, new double[0], new double[0], new double[0], new double[0], new double[0], new double[0], new double[0], new int[0], new int[0], 0);
    }

    /** A karst spring (user request 30.11, docs/underworld-ocean-1.0.md section 7): the head of a stream in the karst
     * rises from a spring pool - a round pool deeper than the stream, with a flooded passage going down into the rock at
     * its bottom (a Vauclusian spring: the Blautopf, the Krupa, the springs of the Dinaric karst). The underground river
     * comes out there. Only at a spring head in the karst, off the frozen and dry lands, for RESURGENCE_SHARE of the
     * heads, and only where the ground round the pool stands a block above its water but on the side the stream leaves by (the
     * bank rule of the channels; no bank is built). {centre x, centre z, radius, water level, direction into the rock x, z}, or null. */
    public double[] resurgence(HydroModel m) {
        double[] r = resurgence;
        if (r == null) {
            r = NO_POOL;
            if (wet && headRun > 0 && length > 8) {
                double[] p0 = pointAt(0), p1 = pointAt(Math.min(8, length));
                long h = HydroModel.hash(widthSeed ^ 0x5E5047CEL, HydroModel.ni(from), HydroModel.nj(from));
                HydroClimate.Setting set = m.setting(from);
                double k = m.inputs.karst((int) Math.floor(p0[0]), (int) Math.floor(p0[1]));
                if ((h >>> 11) * 0x1.0p-53 < RESURGENCE_SHARE && k >= RESURGENCE_KARST && set != HydroClimate.Setting.ARCTIC
                        && set != HydroClimate.Setting.DESERT && set != HydroClimate.Setting.BADLANDS) {
                    double dx = p0[0] - p1[0], dz = p0[1] - p1[1], dl = Math.hypot(dx, dz);
                    int level = waterLevel(m, 0);
                    if (dl > 1e-6 && level != HydroModel.NO_WATER) {
                        dx /= dl; dz /= dl;
                        double rad = 3 + 2 * ((HydroModel.hash(h, 1, 2) >>> 11) * 0x1.0p-53);
                        double cx = p0[0] + dx * rad * 0.45, cz = p0[1] + dz * rad * 0.45;
                        // Natural banks round the pool, but toward the stream: the ground a block and a half beyond its rim
                        // stands above its water (the containment rule never raises natural ground into a bank).
                        boolean held = true;
                        for (int a = 0; a < 24 && held; a++) {
                            double t = a * Math.PI / 12, ux = Math.cos(t), uz = Math.sin(t);
                            if (ux * -dx + uz * -dz > 0.5) continue;
                            held = m.terrain.at(cx + ux * (rad + 1.5), cz + uz * (rad + 1.5)) > level + 1;
                        }
                        if (held) r = new double[]{cx, cz, rad, level, dx, dz};
                    }
                }
            }
            resurgence = r;
        }
        return r.length == 0 ? null : r;
    }
    private volatile double[] resurgence;

    /** On low slopes the first perennial water collects in the saturated floor of the incoming
     * swale. The channel still starts at its flow threshold. The spring is upstream of that point
     * and intersects it, so its water uses the same level without a separate outlet or a rim dam. */
    record Seep(double x, double z, double ux, double uz, double along, double across, int water) {
        double radiusSquared(double bx, double bz) {
            double dx = bx - x, dz = bz - z;
            double a = (dx * ux + dz * uz) / along, b = (dx * uz - dz * ux) / across;
            // Seep lines converge towards the uphill end. Deflect the centre line
            // inside the hollow without detaching the channel from its source.
            b += 0.21 * a * (1 - a * a) * (ux - uz);
            return a * a + b * b * (1.0 + 0.45 * Math.max(-1, Math.min(1, a)));
        }
    }
    private static final Seep NO_SEEP = new Seep(0, 0, 0, 0, 1, 1, HydroModel.NO_WATER);
    private volatile Seep seep;

    Seep seep(HydroModel m) {
        if (headRun <= 0) return null;
        Seep pool = seep;
        if (pool == null) seep = pool = planSeep(m);
        return pool == NO_SEEP ? null : pool;
    }

    // Estimate a shallow perched table from local contributing area and
    // infiltration. This is a headwater proxy, not a groundwater simulation.
    record Swale(double x, double z, double ux, double uz, double run, double bend,
                 double table, int stage) {
        double erode(int bx, int bz, double ground) {
            double along = (bx - x) * ux + (bz - z) * uz;
            if (along <= 0 || along >= run || ground <= stage + .4) return ground;
            double u = along / run;
            double lateral = (bx - x) * uz - (bz - z) * ux - bend * u * (1 - u);
            double edge = Math.abs(lateral) / (2.7 - 1.65 * u);
            if (edge >= 1) return ground;
            double incision = Math.min(1.75, Math.max(0, ground - stage - 1.0 - 1.25 * u));
            return ground - incision * (1 - HydroClimate.smooth(.05, 1, edge))
                    * (1 - HydroClimate.smooth(.22, 1, u));
        }
    }

    private volatile Swale approach;
    Swale approach(HydroModel m) {
        Swale plan = approach;
        if (plan != null) return plan;
        if (!wet || headRun <= 0 || length < 4 || fromSink(m) || resurgence(m) != null) return null;
        long donor = m.mainDonor(from);
        double[] a = donor == HydroModel.NONE ? null : m.pathPoint(donor);
        double[] b = pointAt(Math.min(6, length));
        double dx = a == null ? px[0] - b[0] : a[0] - px[0];
        double dz = a == null ? pz[0] - b[1] : a[1] - pz[0];
        double len = Math.hypot(dx, dz);
        if (len < .01) return null;
        dx /= len; dz /= len;
        double h = m.terrain.at(px[0], pz[0]);
        double left = m.terrain.at(px[0] + 6 * dz, pz[0] - 6 * dx);
        double right = m.terrain.at(px[0] - 6 * dz, pz[0] + 6 * dx);
        double upslope = m.terrain.at(px[0] + 8 * dx, pz[0] + 8 * dz) - h;
        double hollow = HydroClimate.smooth(.10, 1.9, Math.min(left, right) - h);
        double retention = 1 - Math.clamp(m.inputs.infiltration((int)Math.floor(px[0]), (int)Math.floor(pz[0])), 0., 1.);
        double recharge = HydroClimate.smooth(.38, 1.45, m.flow(from) / Math.max(.02, m.area(from))) * retention;
        double storage = recharge * (.32 + .68 * hollow) * HydroClimate.smooth(-.2, 1.2, upslope);
        int level = waterLevel(m, 0);
        double table = level + 1.1 + storage * 2.4;
        approach = plan = new Swale(px[0], pz[0], dx, dz, 8 + 5 * recharge,
                Math.clamp(right - left, -3., 3.), table, level);
        return plan;
    }

    private Seep planSeep(HydroModel m) {
        if (length <= 4 || m.slope(from) >= 0.12 || resurgence(m) != null || fromSink(m)) return NO_SEEP;
        int water = waterLevel(m, 0);
        if (water < HydroModel.SEA_WATER) return NO_SEEP;
        Swale s = approach(m);
        if (s == null) return NO_SEEP;
        double h = m.terrain.at(px[0], pz[0]);
        double wet = Math.clamp((s.table - water - 1.1) / 2.4, 0., 1.);
        if (wet < .06 || s.table < h) return NO_SEEP;
        double dx = s.ux, dz = s.uz;
        double flow = m.flow(from), area = m.area(from);
        double b = 1.14 + .48 * wet + .35 * HydroClimate.smooth(.12, .5, flow);
        double a = 2.82 + 1.4 * wet + .80 * HydroClimate.smooth(.05, .32, area);
        double offset = .30 * Math.clamp(s.bend, -1.0, 1.0);
        double cx = px[0] + dx * a * .54 + dz * offset, cz = pz[0] + dz * a * .54 - dx * offset;
        Seep result = new Seep(cx, cz, dx, dz, a, b, water);
        // Never build a raised source on a floodplain, a sea bank or the edge of a sink.
        double[] pr = new double[2];
        int pad = (int) Math.ceil(1.7 * a) + 1;
        for (int z = (int) cz - pad; z <= (int) cz + pad; z++)
            for (int x = (int) cx - pad; x <= (int) cx + pad; x++) {
                double normalized = result.radiusSquared(x, z);
                if (normalized > 2.5) continue;
                // The first riffle can begin right at the head. Do not put a level pool across
                // that step or cut away the bank holding the higher water.
                if (normalized <= 1) {
                    project(x, z, pr);
                    if (pr[0] <= width(pr[1]) / 2 && waterLevel(m, pr[1]) != water) return NO_SEEP;
                }
                // Heights are continuous. A bank at 64.94 already closes a source at Y64.
                if (m.terrain.at(x, z) < water + 0.5 || m.inputs.sink(x, z)) return NO_SEEP;
            }
        return result;
    }

    /** An oxbow lake (user request 04.12): a crescent of still water beside a wide lowland river - a meander loop the
     * river cut through and left (the Mississippi, the Ob, the Amazon floodplains). Beside a wet reach at least OX_WIDTH
     * wide on a flat floodplain (not in a canyon, not in the arctic or the dry lands), for OX_SHARE of the reaches: a ring
     * sector of radius 14-26 round a centre beside the river, open toward it, a neck of dry ground at least OX_NECK blocks
     * wide between its ends and the channel. Its water stands a block under the lowest natural ground round it (the
     * containment rule cannot raise natural ground), within a block or two of the river's; no other channel near.
     * {centre x, z, radius, half width, water level, direction away from the river x, z}, or null. */
    public double[] oxbow(HydroModel m) {
        double[] o = oxbow;
        if (o == null) {
            double[] c = oxbowCandidate(m);
            o = c == null || !oxbowFree(m, c) ? NO_POOL : c;
            oxbow = o;
        }
        return o.length == 0 ? null : o;
    }
    private volatile double[] oxbow, oxbowCandidate;
    /** The oxbow this reach would have on its own (before its neighbours are asked). */
    double[] oxbowCandidate(HydroModel m) {
        double[] c = oxbowCandidate;
        if (c == null) { c = buildOxbow(m); oxbowCandidate = c; }
        return c.length == 0 ? null : c;
    }
    /** Whether a candidate keeps clear of the other channels and of the candidates of other reaches of higher priority:
     * the lattice nodes alone let the loops of neighbouring reaches cross (audit of aed8b0a2, seed 5551234 X80 Z3420:
     * three crescents over each other). A pure function of the candidates: the same answer from any reach. */
    private boolean oxbowFree(HydroModel m, double[] c) {
        double reachOut = c[2] * 1.25 + c[3];
        int i0 = (int) Math.floor((c[0] - reachOut - 80) / HydroModel.SPACING), i1 = (int) Math.floor((c[0] + reachOut + 80) / HydroModel.SPACING);
        int j0 = (int) Math.floor((c[1] - reachOut - 80) / HydroModel.SPACING), j1 = (int) Math.floor((c[1] + reachOut + 80) / HydroModel.SPACING);
        double[] pr = new double[2];
        for (int i = i0; i <= i1; i++) for (int j = j0; j <= j1; j++) {
            long n = HydroModel.node(i, j);
            if (n == from || m.channel(n) == 0) continue;
            HydroReach r = m.reach(n);
            if (r == null) continue;
            // Another channel through or beside the loop.
            for (int k = 0; k <= 16; k++) {
                double a = -OX_SPAN + 2 * OX_SPAN * k / 16, ux = c[5] * Math.cos(a) - c[6] * Math.sin(a), uz = c[6] * Math.cos(a) + c[5] * Math.sin(a);
                double rr = oxbowRadius(c, a), x = c[0] + ux * rr, z = c[1] + uz * rr;
                if (!r.inBox((int) Math.floor(x), (int) Math.floor(z))) continue;
                r.project(x, z, pr);
                if (pr[0] < r.width(pr[1]) / 2 + c[3] + 4) return false;
            }
            // A neighbour's loop of a higher priority in the way.
            if (!r.wet) continue;
            double[] o = r.oxbowCandidate(m);
            if (o == null) continue;
            double gap = Math.hypot(o[0] - c[0], o[1] - c[1]);
            if (gap < (o[2] * 1.25 + o[3]) + reachOut + 6 && (o[9] > c[9] || o[9] == c[9] && r.from < from)) return false;
        }
        return true;
    }
    static final double OX_SHARE = 0.16, OX_WIDTH = 5, OX_NECK = 6, OX_SPAN = Math.toRadians(118);
    private double[] buildOxbow(HydroModel m) {
        if (!wet || length < 20 || big > 0 || valley == HydroClimate.Valley.CANYON) return NO_POOL;
        long h = HydroModel.hash(widthSeed ^ 0x0B0B0BL, HydroModel.ni(from), HydroModel.nj(from));
        if ((h >>> 11) * 0x1.0p-53 >= OX_SHARE) return NO_POOL;
        double arc = length * 0.5, w = width(arc);
        if (w < OX_WIDTH) return NO_POOL;
        HydroClimate.Setting set = m.setting(from);
        if (set == HydroClimate.Setting.ARCTIC || set.arid || set == HydroClimate.Setting.ALPINE) return NO_POOL;
        int river = waterLevel(m, arc);
        if (river == HydroModel.NO_WATER || river > OX_HIGHEST || Math.abs(waterLevel(m, 0) - waterLevel(m, length)) > 1) return NO_POOL;
        double[] p = pointAt(arc), q = pointAt(Math.min(length, arc + 4));
        double tx = q[0] - p[0], tz = q[1] - p[1], tl = Math.hypot(tx, tz);
        if (tl < 1e-6) return NO_POOL;
        tx /= tl; tz /= tl;
        double side = (HydroModel.hash(h, 3, 4) & 1) == 0 ? 1 : -1, nx = -tz * side, nz = tx * side;
        double u1 = (HydroModel.hash(h, 5, 6) >>> 11) * 0x1.0p-53, u2 = (HydroModel.hash(h, 7, 8) >>> 11) * 0x1.0p-53;
        double radius = 14 + 12 * u1, half = Math.max(2.5, Math.min(4.5, w * 0.4)) * (0.85 + 0.3 * u2);
        double gap = OX_NECK + 2 * u2, offset = w / 2 + gap + half + radius * Math.cos(Math.PI - OX_SPAN) ;
        double cx = p[0] + nx * offset * 1.12, cz = p[1] + nz * offset * 1.12;
        double p1 = ((HydroModel.hash(h, 9, 10) >>> 11) * 0x1.0p-53) * 6.283, p2 = ((HydroModel.hash(h, 11, 12) >>> 11) * 0x1.0p-53) * 6.283;
        double[] shape = {cx, cz, radius, half, 0, nx, nz, p1, p2};
        // The floodplain: the natural ground along the crescent and just beyond its banks.
        double low = Double.POSITIVE_INFINITY, high = Double.NEGATIVE_INFINITY;
        for (int k = 0; k <= 32; k++) {
            double a = -OX_SPAN + 2 * OX_SPAN * k / 32, ux = nx * Math.cos(a) - nz * Math.sin(a), uz = nz * Math.cos(a) + nx * Math.sin(a);
            double r0 = oxbowRadius(shape, a);
            for (double rr : new double[]{r0 - half - 2, r0, r0 + half + 2}) {
                double g = m.terrain.at(cx + ux * rr, cz + uz * rr);
                if (rr != r0) low = Math.min(low, g);
                high = Math.max(high, g);
            }
        }
        int level = (int) Math.floor(low) - 1;
        if (level < river - 1 || level > river + 2 || level < HydroModel.SEA_LEVEL + 1 || high > level + 5) return NO_POOL;
        // No other channel near: the lattice nodes round the crescent carry no water but this river's.
        int i0 = (int) Math.floor((cx - radius - 40) / HydroModel.SPACING), i1 = (int) Math.floor((cx + radius + 40) / HydroModel.SPACING);
        int j0 = (int) Math.floor((cz - radius - 40) / HydroModel.SPACING), j1 = (int) Math.floor((cz + radius + 40) / HydroModel.SPACING);
        for (int i = i0; i <= i1; i++) for (int j = j0; j <= j1; j++) {
            long n = HydroModel.node(i, j);
            if (n == from || n == to || m.channel(n) == 0) continue;
            if (Math.hypot(m.x(n) - cx, m.z(n) - cz) < radius + half + 24) {
                // A node of this same river upstream or downstream is fine if it lies on the river's side.
                double side2 = (m.x(n) - p[0]) * nx + (m.z(n) - p[1]) * nz;
                if (side2 > w / 2 + gap) return NO_POOL;
            }
        }
        return new double[]{cx, cz, radius, half, level, nx, nz, p1, p2, (HydroModel.hash(h, 13, 14) >>> 11) * 0x1.0p-53};
    }
    /** The delta or estuary at the mouth of this reach into the sea (HydroMouth), or null. */
    public HydroMouth mouth(HydroModel m) {
        Object o = mouth;
        if (o == null) {
            HydroMouth b = end == INTO_SEA && wet ? HydroMouth.build(m, this) : null;
            o = b == null ? NO_MOUTH : b;
            mouth = o;
        }
        return o == NO_MOUTH ? null : (HydroMouth) o;
    }
    private volatile Object mouth;
    private static final Object NO_MOUTH = new Object();
    /** Highest river level an oxbow forms beside (lowland floodplains). */
    static final int OX_HIGHEST = 92;
    /** Distance of a point from an oxbow's water edge (negative inside) and its bed there (NaN outside). */
    /** The loop's radius toward the signed angle phi from its axis: an old meander is no circle. */
    static double oxbowRadius(double[] o, double phi) { return o[2] * (1 + 0.13 * Math.sin(2 * phi + o[7]) + 0.07 * Math.sin(3 * phi + o[8])); }
    static double oxbowEdge(double[] o, double x, double z, double[] bed) {
        double dx = x - o[0], dz = z - o[1], r2 = dx * dx + dz * dz;
        // Far from the loop: nothing to compute (most columns of a reach's influence).
        double reach = o[2] * 1.25 + o[3] + 2;
        if (r2 > reach * reach) { if (bed != null) bed[0] = Double.NaN; return Math.sqrt(r2) - reach; }
        double r = Math.sqrt(r2);
        double cos = r < 1e-6 ? 1 : (dx * o[5] + dz * o[6]) / r, ang = Math.acos(Math.max(-1, Math.min(1, cos)));
        double sg = Math.signum(-dx * o[6] + dz * o[5]);
        double half;
        double d;
        if (ang <= OX_SPAN) {
            // Narrower toward the ends of the loop (they silt up first).
            half = o[3] * (0.55 + 0.45 * Math.cos(ang / OX_SPAN * Math.PI / 2));
            d = Math.abs(r - oxbowRadius(o, sg * ang)) - half;
        } else {
            // Rounded ends.
            double re = oxbowRadius(o, sg * OX_SPAN);
            double ex = o[0] + re * (o[5] * Math.cos(OX_SPAN) - o[6] * Math.sin(OX_SPAN) * sg),
                   ez = o[1] + re * (o[6] * Math.cos(OX_SPAN) + o[5] * Math.sin(OX_SPAN) * sg);
            half = o[3] * 0.55;
            d = Math.hypot(x - ex, z - ez) - half;
        }
        if (bed != null) {
            if (d < 0) { double u = Math.min(1, -d / Math.max(1, half)); bed[0] = o[4] - 1 - 1.8 * u; }
            else bed[0] = Double.NaN;
        }
        return d;
    }

    /** Share of the karst spring heads that rise from a spring pool, and the least karst field there. */
    static final double RESURGENCE_SHARE = 0.8, RESURGENCE_KARST = dev.freshgenerator.core.Landforms.KARST + 0.03;
    /** Depth of a spring pool under its water at the rim and at the centre. */
    public static final double SPRING_RIM = 1.5, SPRING_CENTRE = 6;

    double[] pointAt(double arc) {
        int i = 0;
        while (i + 1 < s.length - 1 && s[i + 1] < arc) i++;
        double f = s[i + 1] - s[i] < 1e-9 ? 0 : (arc - s[i]) / (s[i + 1] - s[i]);
        f = Math.max(0, Math.min(1, f));
        return new double[]{px[i] + (px[i + 1] - px[i]) * f, pz[i] + (pz[i + 1] - pz[i]) * f};
    }

    // ---------------------------------------------------------------- cross-section

    /** Carved ground height at a column given its distance to the centreline and arc position, and the water
     * level the reach provides there (NO_WATER outside the channel and pool). Writes {carve, water, inChannel, inPool,
     * hold}: hold is the highest water within REF_BACK blocks upstream (above the water in a riffle zone).
     * bars: point bars may lower the inner bank (no other water body's channel nearby). */
    void evaluate(HydroModel m, double x, double z, double d, double arc, double[] out, boolean bars) {
        evaluate(m, x, z, d, arc, arc, out, bars, m.terrain.at(x, z));
    }
    /** As above, with the valley side (beyond the channel) shaped by the side arc of project. */
    // Distinguish a free face from the apron below it. A fast sheet narrows
    // over the lip and spreads when it strikes a bench. Use the same profile
    // for the two banks but let their actual rock elevations limit widening.
    static double cascadeSpread(int above, int stage, int below, double half) {
        double drop = Math.max(0, above - stage);
        double incoming = HydroClimate.smooth(2, 10, drop);
        double runout = 1 - HydroClimate.smooth(1, 8, stage - below);
        return Math.min(3.4, Math.sqrt(half * drop) * .55) * incoming * (.46 + .54 * runout);
    }

    private double cascadeWidth(HydroModel m, double x, double z, double arc,
                                int stage, double half, double spread) {
        int i = 0;
        while (i + 2 < s.length && s[i + 1] < arc) i++;
        double dx = px[i + 1] - px[i], dz = pz[i + 1] - pz[i];
        double side = Math.copySign(1., dx * (z - pz[i]) - dz * (x - px[i]));
        double contour = noise1(arc * .31 + side * 37.2);
        double resistance = m.terrain.at(x, z) - stage;
        double room = (1 - HydroClimate.smooth(1., 4., resistance))
                    * HydroClimate.smooth(-2.2, -.3, resistance);
        return half + spread * room * Math.clamp(.89 + .58 * contour, .4, 1.36);
    }

    void evaluate(HydroModel m, double x, double z, double d, double arc, double sideArc, double[] out, boolean bars,
                  double ground) {
        Profile p = profile(m);
        double half = width(arc) / 2, carve;
        // A terminal channel closes: it narrows to nothing over its last blocks (contained end pool).
        if (end == TERMINAL) half *= Math.max(0, Math.min(1, (length - arc) / 4));
        int water = HydroModel.NO_WATER;
        boolean channel = false, inPool = false;
        out[4] = HydroModel.NO_WATER;
        if (wet) {
            double at = arc;
            int w = p.waterAt(at);
            out[4] = p.holdAt(at);
            double ref = p.floorAt(at);
            double bed = p.bedAt(at);
            double spread = 0;
            if (fromSink(m) && at < length - 1 && half > MIN_HALF && d <= half + 4.7) {
                // Retain part of the fan as the grade eases. A short hard cut in
                // the influence otherwise pinches the flow just below impact.
                double impact = cascadeSpread(p.waterAt(at - 5), w, p.waterAt(at + 3), half);
                double runout = cascadeSpread(p.waterAt(at - 11), w, p.waterAt(at + 3), half);
                spread = .66 * impact + .34 * runout;
                if (spread > 0) {
                    half = cascadeWidth(m, x, z, arc, w, half, spread);
                    if (d < half) bed -= Math.min(1.6, .48 * spread) * (1 - d / half);
                }
            }
            if (coastal && w <= HydroModel.SEA_WATER + 8 && !p.fall() && half > 1.5) {
                // The inside bend builds a shelf, the outside scours deeper. A shallow riffle
                // remains between pools. Never raise the bed or move the hydraulic steps.
                double run = Math.sin(Math.PI * Math.min(1, arc / length));
                double pocket = HydroClimate.smooth(-.8, .7, noise1(arc / 5.4 + 29));
                double cut = run * (.42 + 1.10 * pocket) * HydroClimate.smooth(1.5, 2.25, half);
                bed -= Math.min(cut, Math.max(0, bed - w + 3.5)) * (1 - .75 * innerBend(x, z, arc));
            }
            // A closed terminal end has no channel left (half = 0): its column is valley floor, never 0/0.
            if (half > MIN_HALF && d <= half) {
                double u = d / half;
                double edge = .4 - .55 * HydroClimate.smooth(.25, 1.7, spread);
                carve = bed + (w + edge - bed) * u * u;
                if (carve <= w && u < .76 && bed == w - 1 && spread == 0 && bars
                        && gentleCreek(p, arc, half, w)) {
                    // Keep the wet outline. Scour only the submerged core, biased to the outside of a bend.
                    double turn = sideCurvature(x, z, arc);
                    carve -= creekScour(u, turn, noise1(arc / 9 + 61), creekWeight(arc, half));
                }
                water = w; channel = true;
            } else {
                double xb = d - half, fpa = floodplainAt(sideArc), bank = bankAt(sideArc), side = sideArc == arc ? ref : p.floorAt(sideArc);
                carve = xb <= fpa ? side + Math.min(0.4 + 1.6 * xb, bank + 0.4) : side + bank + 0.4 + riseAt(sideArc, xb - fpa);
                // On a steep cascade the floor reference (the water REF_BACK blocks upstream) stands far above the local
                // water, and the channel ran in a slot with vertical walls 14-26 blocks high (audits 25.11 Fable M-10,
                // OpenAI, Opus: seed 314159265 X-256 Z2400, a stream falling 1.3 blocks per block). An inner gorge opens
                // from SIDE_ABOVE blocks over the local water, its walls rising NOTCH blocks per block until they meet the
                // valley side (the floor itself stays: a lower stretch of a winding stream must not cut under the upper
                // one). The containment rule (HydroField.column) holds a riffle's water with banks up to two blocks over it.
                double local = (sideArc == arc ? w : p.waterAt(sideArc)) + SIDE_ABOVE;
                if (side > local) carve = Math.min(carve, local + 0.4 + amphitheatre(p, x, z, arc) * xb);
                if (half < 3.5 && xb < 7 && side > w + 1 && p.holdAt(at) > w) {
                    // Scour an apron outwards from the retained bank instead of stopping
                    // at a vertical dirt face. The final containment pass retains the high edge.
                    double resistant = noise1(arc / 5.5 + 76);
                    double rise = .56 + .23 * resistant;
                    double apron = w + 2.1 + rise * xb;
                    double k = (1 - HydroClimate.smooth(1.9, 3.5, half)) * (1 - HydroClimate.smooth(3, 7, xb));
                    carve -= k * Math.max(0, carve - apron);
                }
                // Point bars (player report 23.11: creeks ran between two vertical banks everywhere, like a dug ditch).
                // On the inner side of a bend the bank rises gently from a shelf level with the water - a gravel or
                // grass bar - while the outer bank stays a cut bank. The bar never drops below the water REF_BACK
                // blocks upstream plus 0.4 (a bank top at that block): the flowing water of a riffle step still
                // stays in the channel.
                if (bars && xb <= fpa && half > MIN_HALF) {
                    double turn = sideCurvature(x, z, arc);
                    double inner = HydroClimate.smooth(BAR_K0, BAR_K1, turn);
                    if (inner > 0) {
                        double bar = p.holdAt(at) + 0.4 + xb / (BAR_RUN + BAR_PER_WIDTH * 2 * half);
                        carve += (Math.min(carve, bar) - carve) * inner;
                    }
                    if (xb < 3.5 && bed == w - 1 && spread == 0 && gentleCreek(p, arc, half, w)) {
                        carve = creekBank(carve, w, xb, turn, noise1(arc / 11 + 83), creekWeight(arc, half));
                    }
                }
            }
            // Below a lip only: the pool hugs the cliff but never removes the lip itself.
            int pi = p.pool(x, z, at);
            if (pi >= 0) {
                double q = p.poolDistance(pi, x, z);
                double pool = p.poolLevel[pi] - p.poolDepth[pi] * (1 - q * q);
                if (pool < carve) carve = pool;
                water = p.poolLevel[pi]; channel = true; inPool = true;
            } else if (!channel && p.fall()) {
                // Use the very same irregular rim for the dry talus as for the scoured
                // bowl. Protect the upstream lip and leave the downstream riffle alone.
                carve = poolApron(p, x, z, at, d - half, carve);
                carve = fallShoulder(p, x, z, at, d - half, carve, ground);
            }
        } else {
            double bed = p.bedAt(arc);
            if (half > MIN_HALF && d <= half) { double u = d / half; carve = bed + 0.2 * u * u * u * u; channel = true; }
            else {
                double xb = d - half, side = sideArc == arc ? bed : p.bedAt(sideArc);
                carve = side + 0.2 + Math.min(1.8 * xb, bankAt(sideArc)) + riseAt(sideArc, xb - floodplainAt(sideArc));
            }
        }
        out[0] = carve; out[1] = water; out[2] = channel ? 1 : 0; out[3] = inPool ? 1 : 0;
    }

    // Work between hydraulic controls only. Coastal reaches already have a separate scour profile.
    private boolean gentleCreek(Profile p, double arc, double half, int w) {
        return !coastal && end == INTO_CHANNEL && headRun == 0 && !p.fall()
                && (valley == HydroClimate.Valley.LOWLAND || valley == HydroClimate.Valley.HILL)
                && half > 1.2 && half < 3 && p.holdAt(arc) == w && p.waterAt(arc + 4) == w;
    }

    private double creekWeight(double arc, double half) {
        return HydroClimate.smooth(1, 5, Math.min(arc, length - arc))
                * HydroClimate.smooth(1.2, 1.6, half) * (1 - HydroClimate.smooth(2.4, 3, half));
    }

    // A broad pool separated from the next one by an uncut riffle. The extra depth stays below one block.
    static double creekScour(double u, double turn, double noise, double weight) {
        double bend = HydroClimate.smooth(BAR_K0, BAR_K1, Math.abs(turn));
        double pool = HydroClimate.smooth(.04, .54, noise + .32 * bend);
        double bias = .79 - .62 * Math.copySign(bend, turn) * u;
        return weight * pool * Math.min(.98, bias) * (1 - HydroClimate.smooth(.36, .76, u));
    }

    // Soften the short rise behind the waterline, retaining a steeper outer bank and the existing point bars.
    static double creekBank(double carve, int water, double edge, double turn, double noise, double weight) {
        double outer = HydroClimate.smooth(BAR_K0, BAR_K1, -turn);
        double ramp = water + .69 + .52 * edge + .26 * noise + .67 * outer;
        double cut = Math.clamp(carve - ramp, 0, 1);
        return carve - cut * weight * (1 - HydroClimate.smooth(1.5, 3.5, edge));
    }

    static double poolApron(Profile p, double x, double z, double arc, double edge, double carve) {
        for (int i = 0; i < p.poolR.length; i++) {
            double along = arc - p.fallArcs[i];
            if (along <= -4 || p.waterAt(arc) < p.poolLevel[i]) continue;
            // The fractional lip and the integer water step can differ by part of a
            // block. Neither side of that sliver should stand proud of both slopes.
            // A pool truncated at the lip otherwise cuts one long straight cliff across
            // both shoulders. Wrap the dry slope around the sides, outside the last
            // intact block of the incoming bank. Never reach the preceding cascade.
            if (i > 0 && arc <= p.fallArcs[i - 1] + .5) continue;
            double flank = HydroClimate.smooth(1.05, 3.25, edge);
            if (along <= 0 && flank == 0) continue;
            double dx = x - p.poolX[i], dz = z - p.poolZ[i];
            double far = 1.25 * POOL_STRETCH * (p.poolR[i] + 5);
            if (dx * dx + dz * dz > far * far) continue;
            double rim = (p.poolDistance(i, x, z) - 1) * p.poolR[i];
            if (rim >= 5) continue;
            double lip = Math.max(p.waterAt(arc) == p.poolLevel[i] ? HydroClimate.smooth(0, 2, along) : 0,
                    flank * HydroClimate.smooth(-4, -.25, along));
            double shoulder = p.poolLevel[i] + 1.25 + .78 * Math.max(0, rim) + .55 * Math.max(0, -along);
            // Limit the additional upstream cut: two adjacent tributaries can project
            // the same bank onto opposite sides of a fall. Preserve the main cliff.
            double excess = Math.max(0, carve - shoulder);
            double cut = Math.min(3.75, excess);
            cut += HydroClimate.smooth(0, 3, along) * (excess - cut);
            carve -= lip * (1 - HydroClimate.smooth(1, 5, rim)) * cut;
        }
        return carve;
    }

    // At a high fall the local water stage jumps across the lip. Using it as the
    // sole wall reference projects the entire vertical face sideways into dry
    // ground. Wrap the slope around the bowl, leaving the jet and its bank intact.
    static double fallShoulder(Profile p, double x, double z, double arc, double edge, double carve, double ground) {
        if (edge <= 1.05) return carve;
        for (int i = 0; i < p.fallArcs.length; i++) {
            double height = p.fallTop[i] - p.poolLevel[i];
            double along = arc - p.fallArcs[i];
            if (height <= 8 || along <= -10 || along >= 6 || p.waterAt(arc) < p.poolLevel[i]) continue;
            if (i > 0 && arc <= p.fallArcs[i - 1] + .5) continue;
            double outside = Math.max(0, p.stretched(i, x - p.poolX[i], z - p.poolZ[i]) - p.poolR[i]);
            if (outside >= 10) continue;
            // The higher of the bank descending away from the incoming stream
            // and the rock rising out of the plunge pool. Keep elevated ridges.
            // Count the cut already made by the pool toward the bank's slope
            // limit. Otherwise a low shelf can sink again below a high lip.
            // A bend can project two neighbouring columns onto different
            // reaches. Keep the extra relief shallow except at very high falls.
            double limit = 7 + 10 * HydroClimate.smooth(20, 30, height);
            double bank = ground - Math.min(limit, 5 * (edge - 1.05));
            double foot = p.poolLevel[i] + SIDE_ABOVE + 1.8 * outside + 2.4 * Math.max(0, -along);
            double cut = Math.min(ground, carve) - Math.max(bank, foot);
            if (cut <= 0) continue;
            double weight = HydroClimate.smooth(8, 15, height)
                    * (1 - HydroClimate.smooth(5, 16, ground - p.fallTop[i]))
                    * (1 - HydroClimate.smooth(5, 10, Math.max(-along, outside)))
                    * (1 - HydroClimate.smooth(2, 6, along));
            if (weight > 0) carve = Math.min(carve, ground) - weight * Math.min(.75 * height, cut);
        }
        return carve;
    }

    /** Channel width from which a waterfall digs its plunge pool by the full drop term. */
    static final double POOL_FULL_WIDTH = 6;
    /** How much longer a plunge pool runs downstream than its radius across. */
    static final double POOL_STRETCH = 1.7;

    /** Wall slope of the inner gorge at a column (blocks per block): NOTCH, gentler round the plunge pool of a waterfall
     * below its lip - an amphitheatre opening downward instead of a slot with near-vertical walls (audit 26.11 Opus N-8;
     * Lamb & Dietrich 2009). Its radius grows with the height of the fall and wanders a little round the pool. */
    static double amphitheatre(Profile p, double x, double z, double arc) {
        double notch = NOTCH;
        for (int f = 0; f < p.fallArcs.length; f++) {
            if (arc < p.fallArcs[f] + 0.5) continue;
            double dx = x - p.poolX[f], dz = z - p.poolZ[f], dist = p.stretched(f, dx, dz);
            int height = p.fallTop[f] - p.poolLevel[f];
            double wander = 1 + 0.18 * Math.sin(3 * Math.atan2(dz, dx) + p.poolX[f] * 0.37);
            double reach = (p.poolR[f] + Math.max(4, AMPH_SHARE * height)) * wander;
            if (dist >= reach) continue;
            double t = HydroClimate.smooth(p.poolR[f], reach, dist);
            notch = Math.min(notch, AMPH_NOTCH + (NOTCH - AMPH_NOTCH) * t);
        }
        return notch;
    }
    /** Amphitheatre wall slope next to the pool and its extent beyond the pool as a share of the fall height. */
    static final double AMPH_NOTCH = 1.25, AMPH_SHARE = 0.45;

    boolean connected(HydroReach o) { return to == o.to || to == o.from || o.to == from; }
    /** Whether o continues this river at a node (the reach downstream of which this one is the main donor, or the
     * main donor reach upstream of this one): the same water profile, not a tributary or a sibling. */
    boolean sameRiver(HydroReach o) { return (to == o.from && mainstem) || (o.to == from && o.mainstem); }

    /** 0..1: how much a column lies on the inner side of a bend (signed curvature of the centreline at the arc,
     * BAR_K0..BAR_K1 radians per block, toward the column's side). */
    double innerBend(double x, double z, double arc) {
        return HydroClimate.smooth(BAR_K0, BAR_K1, sideCurvature(x, z, arc));
    }

    private double sideCurvature(double x, double z, double arc) {
        int lo = 0, hi = s.length - 1;
        while (hi - lo > 1) { int mid = (lo + hi) >>> 1; if (s[mid] <= arc) lo = mid; else hi = mid; }
        double sl = s[hi] - s[lo], f = sl < 1e-9 ? 0 : Math.max(0, Math.min(1, (arc - s[lo]) / sl));
        double tx = px[hi] - px[lo], tz = pz[hi] - pz[lo];
        double cx = px[lo] + tx * f, cz = pz[lo] + tz * f;
        double side = tx * (z - cz) - tz * (x - cx);
        double k = bend[lo] + (bend[hi] - bend[lo]) * f;
        return Math.signum(side) * k;
    }
    static final double BAR_K0 = 0.003, BAR_K1 = 0.015, BAR_RUN = 2, BAR_PER_WIDTH = 0.5;

    // ---------------------------------------------------------------- pockets

    /** Closed hollows beside a channel whose water stands above them (a river held at the level of a lake further
     * down, crossing low ground the lattice does not resolve): the water fills them in the game anyway, as a spill
     * of flowing water (audit of this round: seed 42 X-3531 Z-3420, a stream held at 72 beside a pocket at 69.5,
     * 163 blocks after the ticks). They are generated as still ponds at the channel level instead. A pocket is a
     * 4-connected set of columns whose natural ground is at or below the water, touching the channel, within
     * POCKET_REACH blocks of it, under a constant water level, and closed: a low column farther out means an open
     * hollow (the water would leave), which is left as it is. Computed once per reach (geometry and levels only),
     * the same whatever column asks first. */
    static final class Pockets {
        static final Pockets NONE = new Pockets(0, 0, 0, 0, new long[0], HydroModel.NO_WATER);
        final int x0, z0, w, h, level;
        final long[] bits;
        Pockets(int x0, int z0, int w, int h, long[] bits, int level) { this.x0 = x0; this.z0 = z0; this.w = w; this.h = h; this.bits = bits; this.level = level; }
        int levelAt(int x, int z) {
            int a = x - x0, b = z - z0;
            if (a < 0 || b < 0 || a >= w || b >= h) return HydroModel.NO_WATER;
            int i = a + w * b;
            return (bits[i >>> 6] & (1L << (i & 63))) != 0 ? level : HydroModel.NO_WATER;
        }
    }
    static final int POCKET_REACH = 24, POCKET_MAX = 4000;

    /** Water level of a pocket pond at a column, or NO_WATER. */
    int pocketLevel(HydroModel m, int x, int z) {
        if (!wet) return HydroModel.NO_WATER;
        Pockets p = pockets;
        if (p == null) pockets = p = findPockets(m);
        return p.levelAt(x, z);
    }

    private Pockets findPockets(HydroModel m) {
        Profile prof = profile(m);
        // Only a reach whose water stands above a bank can have pockets: water at or above the bank ceiling + 1
        // (the ceiling is a block below the lowest bank sample).
        int lo = Integer.MAX_VALUE, hi = Integer.MIN_VALUE;
        boolean perched = false;
        for (int i = 0; i < px.length; i++) {
            int w = prof.waterAt(s[i]);
            lo = Math.min(lo, w); hi = Math.max(hi, w);
            if (w > bankCeil[i] + 1) perched = true;
        }
        if (!perched || lo != hi) return Pockets.NONE;
        int level = lo;
        double reach = maxWidth() / 2 + POCKET_REACH + 1;
        int x0 = (int) Math.floor(minX + influence - reach), z0 = (int) Math.floor(minZ + influence - reach);
        int x1 = (int) Math.ceil(maxX - influence + reach), z1 = (int) Math.ceil(maxZ - influence + reach);
        int w = x1 - x0 + 1, h = z1 - z0 + 1;
        if ((long) w * h > 1 << 20) return Pockets.NONE;
        // 0 wall/outside, 1 channel, 2 low candidate, 3 low but beyond the strip (an outlet)
        byte[] cls = new byte[w * h];
        double[] pr = new double[2];
        for (int b = 0; b < h; b++) for (int a = 0; a < w; a++) {
            int x = x0 + a, z = z0 + b;
            project(x, z, pr);
            double half = width(pr[1]) / 2;
            if (half > MIN_HALF && pr[0] <= half) { cls[a + w * b] = 1; continue; }
            if (m.terrain.at(x, z) > level) continue;
            cls[a + w * b] = pr[0] <= half + POCKET_REACH ? (byte) 2 : (byte) 3;
        }
        long[] bits = new long[(w * h + 63) >>> 6];
        boolean[] seen = new boolean[w * h];
        int[] queue = new int[64];
        int found = 0;
        for (int start = 0; start < w * h; start++) {
            if (cls[start] != 2 || seen[start] || !touchesChannel(cls, w, h, start)) continue;
            int head = 0, tail = 0;
            boolean open = false;
            seen[start] = true; queue[tail++] = start;
            while (head < tail) {
                int i = queue[head++], a = i % w, b = i / w;
                for (int d = 0; d < 4; d++) {
                    int na = a + (d == 0 ? 1 : d == 1 ? -1 : 0), nb = b + (d == 2 ? 1 : d == 3 ? -1 : 0);
                    if (na < 0 || nb < 0 || na >= w || nb >= h) { open = true; continue; }
                    int ni = na + w * nb;
                    if (cls[ni] == 3) { open = true; continue; }
                    if (cls[ni] != 2 || seen[ni]) continue;
                    seen[ni] = true;
                    if (tail == queue.length) queue = java.util.Arrays.copyOf(queue, Math.min(w * h, queue.length * 2));
                    queue[tail++] = ni;
                }
                if (tail > POCKET_MAX) open = true;
            }
            if (open) continue;
            for (int q = 0; q < tail; q++) { int i = queue[q]; bits[i >>> 6] |= 1L << (i & 63); }
            found += tail;
        }
        return found == 0 ? Pockets.NONE : new Pockets(x0, z0, w, h, bits, level);
    }
    private static boolean touchesChannel(byte[] cls, int w, int h, int i) {
        int a = i % w, b = i / w;
        return (a + 1 < w && cls[i + 1] == 1) || (a > 0 && cls[i - 1] == 1) || (b + 1 < h && cls[i + w] == 1) || (b > 0 && cls[i - w] == 1);
    }

    /** Chance of a rock-step waterfall on a reach that drops three or more blocks. */
    static double knickChance(HydroClimate.Setting s) {
        return switch (s) {
            case ALPINE -> 0.55; case TROPICAL -> 0.45; case SAVANNA, BADLANDS, DESERT -> 0.35; case BOREAL -> 0.30;
            case ARCTIC -> 0.25; case TEMPERATE -> 0.18; case WETLAND -> 0.0;
        };
    }

    /** Ordinary wet headwater spring (non-karst resurgence): {x, z, water level, uphill dir x, uphill dir z, slope},
     * or null when this reach is not a spring head or already opens as a karst resurgence. */
    double[] headwater(HydroModel m) {
        if (!wet || headRun <= 0 || length <= 4 || resurgence(m) != null) return null;
        int level = waterLevel(m, 0);
        if (level == HydroModel.NO_WATER) return null;
        double[] p0 = pointAt(0), p1 = pointAt(Math.min(6, length));
        double dx = p0[0] - p1[0], dz = p0[1] - p1[1], dl = Math.hypot(dx, dz);
        if (dl < 1e-6) return null;
        return new double[]{p0[0], p0[1], level, dx / dl, dz / dl, m.slope(from)};
    }

    /** Plunge pools of waterfalls on this reach whose spray margin reaches [x0..x1] x [z0..z1]:
     * {centre x, centre z, radius, pool water level, lip water level} each. */
    void addPlungePools(HydroModel m, int x0, int z0, int x1, int z1, java.util.List<double[]> out) {
        if (!wet || maxX < x0 - 8 || minX > x1 + 8 || maxZ < z0 - 8 || minZ > z1 + 8) return;
        Profile p = profile(m);
        for (int f = 0; f < p.poolX.length; f++) {
            double r = p.poolR[f] + 6;
            if (p.poolX[f] + r >= x0 && p.poolX[f] - r <= x1 && p.poolZ[f] + r >= z0 && p.poolZ[f] - r <= z1)
                out.add(new double[]{p.poolX[f], p.poolZ[f], p.poolR[f], p.poolLevel[f], p.fallTop[f]});
        }
    }

    /** Whether a column lies in this reach's channel - the channel test of {@link #evaluate}, without plunge
     * pools (geometry only: lake fills use it before any water level is known). */
    boolean inChannel(int x, int z, double[] scratch) {
        if (!inBox(x, z)) return false;
        project(x, z, scratch);
        double d = scratch[0], arc = scratch[1], half = width(arc) / 2;
        if (end == TERMINAL) half *= Math.max(0, Math.min(1, (length - arc) / 4));
        return half > MIN_HALF && d <= half;
    }
    static final double MIN_HALF = 1e-6;
}
