package dev.freshgenerator.core;

import java.util.Objects;

/** Immutable, world-coordinate ice geometry. Values express Minecraft scale, not
 * a dynamic mass-balance, calving or climate simulation. No chunk state or RNG. */
public final class GlacialIce {
    private GlacialIce() { }
    private static final OceanColumn NO_OCEAN=new OceanColumn(1,0,0,false);
    private static final LandColumn NO_LAND=new LandColumn(0,0,0,false,0);
    public record OceanColumn(int baseY,int topY,int snowDepth,boolean blue) {
        public boolean present(){return baseY<=topY;}
    }
    /** Positive concavity denotes a sheltered hollow; slope is rise/run. */
    public record LandSite(double height,double slope,double concavity,double coldness,double uphillSnowSupply,
                           double gradientX,double gradientZ) {
        public LandSite(double height,double slope,double concavity,double coldness,double uphillSnowSupply) {
            this(height,slope,concavity,coldness,uphillSnowSupply,slope,0);
        }
        public LandSite {
            for(double v:new double[]{height,slope,concavity,coldness,uphillSnowSupply,gradientX,gradientZ})
                if(!Double.isFinite(v))throw new IllegalArgumentException("Nonfinite glacier input");
            if(slope<0||coldness<0||coldness>1||uphillSnowSupply<0||uphillSnowSupply>1)
                throw new IllegalArgumentException("Invalid glacier site");
        }
    }
    public record LandColumn(int thickness,int snowDepth,int crevasseDepth,boolean moraine,double coverage) { }

    /** Continuous solid columns include both the exposed massif and its keel.
     * Ocean biome selection remains the adapter's responsibility. A shallow or
     * above-water floor cannot acquire an iceberg from this function. */
    public static OceanColumn ocean(long seed,int x,int z,int seaLevel,int seaFloor,double coldSuitability) {
        unitInput(coldSuitability);
        if(seaLevel< -50||seaLevel>270)throw new IllegalArgumentException("Unsupported sea level");
        if(coldSuitability<=.35||seaFloor>=seaLevel-5)return NO_OCEAN;
        double climate=smooth(.35,.85,coldSuitability);int bottom=seaLevel,top=seaLevel-1,snow=0;boolean blue=false;
        // Independent scales and jitter avoid rows of equally sized objects. Bergs drift in fields (audit 01.12: an even
        // dotting of bergs of one size over a cold coast): calving zones a few kilometres across hold most of them, open
        // water between holds few; most bergs are small pieces, few are big, and the big ones are often tabular. The
        // field is read at the centre of each berg, so a berg is whole or absent.
        // Giants shrink to nothing toward warmer water through the same continuous climate factor as every berg (a
        // threshold on the coldness of the column would cut a giant along the contour).
        double giantClimate=climate*smooth(GIANT_COLD_FROM,GIANT_COLD_FULL,coldSuitability);
        for(int scale=0;scale<4;scale++){
            if(scale==3&&giantClimate<=0)break;
            int cell=CELLS[scale];
            int cx=Math.floorDiv(x,cell),cz=Math.floorDiv(z,cell);
            for(int dz=-1;dz<=1;dz++)for(int dx=-1;dx<=1;dx++){
                long id=hash(seed^((scale+1)*0x52C90A17L),cx+dx,cz+dz);
                double roll=unit(id);
                if(roll>CHANCES[scale])continue;
                double centerX=(cx+dx+random(id,1))*cell;
                double centerZ=(cz+dz+random(id,2))*cell;
                if(roll>CHANCES[scale]*DRIFT_FLOOR[scale]+CHANCES[scale]*(1-DRIFT_FLOOR[scale])*drift(seed,centerX,centerZ))continue;
                // Sizes lean to the small end of each scale (calving gives many fragments, few big blocks).
                double size=Math.pow(random(id,3),SIZE_SKEW[scale]);
                double radius=scale==0?2.5+7.5*size:scale==1?10+10*size:scale==2?23+20*size:40+20*size;
                // Early bounds matter when sampled for every column of a region.
                if(Math.abs(x-centerX)>radius*1.55||Math.abs(z-centerZ)>radius*1.55)continue;
                OceanColumn column=iceberg(id,x,z,centerX,centerZ,radius,scale,seaLevel,seaFloor,scale==3?giantClimate:climate);
                if(!column.present())continue;
                bottom=Math.min(bottom,column.baseY());
                if(column.topY()>top){top=column.topY();snow=column.snowDepth();blue=column.blue();}
            }
        }
        return top<seaLevel?NO_OCEAN:new OceanColumn(bottom,top,snow,blue);
    }
    private static OceanColumn iceberg(long id,int x,int z,double cx,double cz,double radius,int scale,
                                        int sea,int floor,double climate) {
        double angle=random(id,4)*Math.PI*2,ca=Math.cos(angle),sa=Math.sin(angle);
        double px=x-cx,pz=z-cz;
        double u=(px*ca+pz*sa)/(radius*(.95+.20*random(id,5)));
        double v=(-px*sa+pz*ca)/(radius*(.72+.28*random(id,6)));
        double theta=Math.atan2(v,u),phase=random(id,7)*Math.PI*2;
        // A radial outline stays connected to its core while making uneven lobes
        // and erosional bays. Its parameters vary independently for each object.
        double outline=.96+.10*Math.sin(3*theta+phase)+.065*Math.sin(5*theta+random(id,8)*6.28)
            +.035*Math.sin(9*theta+random(id,9)*6.28);
        outline-=.16*Math.pow(Math.max(0,Math.cos(theta-random(id,10)*6.28)),12);
        double q=Math.hypot(u,v)/(outline*Math.sqrt(climate));
        if(q>=1)return NO_OCEAN;
        double edge=smooth(0,.23,1-q),rounded=Math.pow(Math.max(0,1-q*q),.48+.95*random(id,11));
        double angular=Math.max(0,1-Math.max(Math.abs(u)*.72,Math.abs(v)*(.65+.40*random(id,12))));
        double lobes=0;
        int peaks=scale==2?4:scale==1?3:2;
        for(int p=0;p<peaks;p++){
            double a=random(id,20+p*4)*6.28,d=.10+.45*random(id,21+p*4);
            double distance=Math.hypot(u-Math.cos(a)*d,v-Math.sin(a)*d);
            double peak=Math.max(0,1-distance/(.40+.45*random(id,22+p*4)));
            lobes=Math.max(lobes,peak*(.70+.30*random(id,23+p*4)));
        }
        double style=random(id,13),profile=edge*(.22+.78*Math.max(lobes,(1-style)*rounded+style*angular));
        double maximum=scale==0?3+9*random(id,14):scale==1?10+13*random(id,14):scale==2?20+25*random(id,14):10+8*random(id,14);
        // Tabular bergs (broken from an ice shelf or a floating tongue): a flat top a little domed, sheer sides - every
        // giant, a third of the big ones, a fifth of the middle ones. Lower than the pinnacled ones of their size.
        if(random(id,30)<TABULAR[scale]){
            profile=edge*(.90+.10*rounded);
            if(scale<3)maximum*=.55;
        }
        int exposed=Math.max(1,(int)Math.floor(maximum*Math.sqrt(climate)*profile));
        int weather=unit(hash(id^0xD0A9L,x,z))>.88&&q>.60?1:0;
        exposed=Math.max(1,exposed-weather);
        // Draft is constrained by the available water column/world floor.
        int draft=Math.max(3,(int)Math.ceil(maximum*(2.4+2.0*random(id,15))*Math.sqrt(Math.max(0,1-q*q))));
        // A berg floats (user report 30.11: "almost all of them go down to the floor like pillars"): its keel keeps clear
        // of the floor over deep water - the ocean of the current world is ~85 blocks deep, less than the keel of a big
        // berg in proportion - and only in shallow water does it run aground.
        // Code audit 01.12 (06 2.5): the clearance grows continuously with the water depth - aground (1 block) up to 12
        // blocks of water, 8 blocks from 24 (and 20% of the depth beyond, as before). The former switch at 16 blocks
        // (aground at 15, 8 blocks up at 16) cut the underside of a berg on the shelf into a step along the isobath.
        int water=sea-floor,keel=water-(int)Math.round(keelClearance(water));
        // Clamped by the water, the keel keeps the rounded underside of the berg: one cap for every column made small bergs
        // flat-bottomed pillars of one cross-section down to 8 blocks over the floor (audit of c3dd6c0b, 17: seed
        // 7530314643498206 X-2903 Y49..73 Z-3986).
        draft=Math.min(draft,Math.max(3,(int)Math.round(keel*Math.pow(Math.max(0,1-q*q),.35))));
        // A berg is no deeper than STABLE times its half width: a narrower one rolls over until it lies on its side. A berg
        // 5 blocks across stood as a pillar from Y70 down to Y29 (audit of 4970713a, seed 933550359201208 X-337 Z-1443).
        double half=radius*Math.min(.95+.20*random(id,5),.72+.28*random(id,6))*Math.sqrt(climate);
        draft=Math.min(draft,Math.max(3,(int)Math.round(STABLE*half*Math.sqrt(Math.max(0,1-q*q)))));
        int base=Math.max(Math.max(-63,floor+1),sea-draft);
        if(base>=sea-1)return NO_OCEAN;
        // Hydrostatic proportion: above-water freeboard scales with actual submerged draft so bergs over shallow/medium
        // shelves cannot stand 50-65% above water while deep-ocean massifs keep their full height.
        int actualDraft=sea-base;
        exposed=Math.min(exposed,Math.max(1,(int)Math.floor(actualDraft*MAX_FREEBOARD_RATIO)));
        int top=sea+exposed;
        int snow=1+(int)Math.floor(2*smooth(.3,.9,profile)*random(id,16));
        return new OceanColumn(base,top,snow,random(id,17)>.68&&q<.85);
    }

    /** Cells, base chances, how much of a chance remains outside the drift fields, size skew and tabular share of the four
     * scales of bergs: fragments, middle, big and giant tabular (only in the coldest water). */
    private static final int[] CELLS={48,192,384,768};
    private static final double[] CHANCES={.78,.30,.16,.10},DRIFT_FLOOR={.12,.25,.45,.30},SIZE_SKEW={2.2,1.6,1.6,1},TABULAR={0,.2,.35,1};
    /** Coldness over which giant tabular bergs grow in (polar seas off ice shelves). */
    static final double GIANT_COLD_FROM=.75,GIANT_COLD_FULL=.95;
    /** Drift fields of bergs 0..1: two octaves of a slow noise (about 700 and 260 blocks). */
    static double drift(long seed,double x,double z){
        return smooth(-.15,.45,.7*noise(seed^0x6C1A55L,x/700.0,z/700.0)+.3*noise(seed^0x2F4D19L,x/260.0,z/260.0));
    }

    /** Greatest draft of a berg in its half widths, and maximum above-water freeboard as a share of actual draft. */
    static final double STABLE=2.4,MAX_FREEBOARD_RATIO=.50;
    /** Clearance (blocks) between the keel of a floating berg and the floor, continuous in the water depth. */
    public static double keelClearance(int water){
        if(water<=12)return 1;
        if(water>=24)return Math.max(8,Math.ceil(.2*water));
        return 1+7*smooth(12,24,water);
    }

    /** Mountain ice accumulates in sufficiently cold, supplied, sheltered terrain.
     * Broad ice caps and lower tongues have distinct topographic responses. */
    public static LandColumn land(long seed,int x,int z,LandSite site) {
        Objects.requireNonNull(site);
        double cold=smooth(.50,.90,site.coldness()),high=smooth(115,185,site.height());
        double shelter=smooth(-.6,1.8,site.concavity());
        double retention=1-smooth(.65,1.45,site.slope());
        double supply=.15+.85*site.uphillSnowSupply();
        double tongue=cold*high*supply*(.25+.75*shelter);
        double cap=.72*smooth(.82,.98,site.coldness())*smooth(195,270,site.height())
            *(1-smooth(.35,.90,site.slope()));
        double potential=Math.max(tongue,cap)*retention;
        double basin=.65*noise(seed^0x913CE7L,x/237.0,z/237.0)+.35*noise(seed^0x719B32L,x/79.0,z/79.0);
        // Topographic supply/shelter determine the tongue. This weak field only
        // varies its margin and cannot put a glacier on unsuitable terrain.
        double margin=.28+.06*basin;
        double coverage=smooth(0,.58,potential-margin);
        int maximum=Math.max(0,Math.min(28,(int)Math.floor(319-site.height())));
        int thickness=Math.min(maximum,(int)Math.floor(28*coverage));
        if(thickness==0)return NO_LAND;
        // Crevasses occupy only part of a patch and never sever its basal ice.
        // Updated realism audit (GU-02): the flow direction switched from the seed direction to the downslope one
        // at exactly |gradient| 0.02 (a 1e-12 change moved a crack by two blocks); both now blend over 0.01..0.03.
        double norm=Math.hypot(site.gradientX(),site.gradientZ()),turn=Math.cos(random(seed,119)*6.28),side=Math.sin(random(seed,119)*6.28);
        double toSlope=smooth(.01,.03,norm),flowX=(1-toSlope)*turn,flowZ=(1-toSlope)*side;
        if(norm>0){flowX-=toSlope*site.gradientX()/norm;flowZ-=toSlope*site.gradientZ()/norm;}
        double flowNorm=Math.hypot(flowX,flowZ);
        if(flowNorm<1e-9){flowX=turn;flowZ=side;}else{flowX/=flowNorm;flowZ/=flowNorm;}
        // Fracture lines run across flow; their phase changes along its axis. 0.9.2 (realism audit, X/Y/Z):
        // the phase was measured from the world origin, so a small turn of the flow direction on a curved
        // slope moved it in proportion to the coordinates - near X8192 the lines broke into rows of dashes.
        // Each crack field is anchored to a nearby grid point (own random phase). Updated realism audit (GU-01):
        // averaging the four thresholded line masks made grid nodes (one sharp mask) and cell centres (four weak
        // ones) differ - any crack 8.6% / 22%, deep cracks 5.1% / 0.3%. The anchors' phases are blended instead
        // (as unit vectors at twice the angle, the line pattern repeats every pi) and one line field is drawn
        // with the blended phase: the same depth statistics everywhere, the phase is continuous, and it is
        // still independent of the distance from the origin.
        int ax0=Math.floorDiv(x,CRACK_CELL),az0=Math.floorDiv(z,CRACK_CELL);
        double tx=smooth(0,1,(x-ax0*CRACK_CELL)/(double)CRACK_CELL),tz=smooth(0,1,(z-az0*CRACK_CELL)/(double)CRACK_CELL);
        double wobble=.8*noise(seed^0x3B950FL,x/31.0,z/31.0),re=0,im=0;
        for(int a=0;a<=1;a++)for(int b=0;b<=1;b++){
            double weight=(a==0?1-tx:tx)*(b==0?1-tz:tz);if(weight==0)continue;
            int ax=(ax0+a)*CRACK_CELL,az=(az0+b)*CRACK_CELL;
            double local=2*(((x-ax)*flowX+(z-az)*flowZ)/8.5+6.283185307179586*unit(hash(seed^0x51A7C3L,ax,az)));
            re+=weight*Math.cos(local);im+=weight*Math.sin(local);
        }
        double across=.5*Math.atan2(im,re);
        double lines=smooth(.92,.995,Math.abs(Math.sin(across+wobble)));
        double strain=smooth(.12,.75,site.slope());
        double fissure=lines*smooth(-.10,.45,noise(seed^0xAAE751L,x/43.0,z/43.0));
        int crack=(int)Math.floor((2+8*strain)*fissure);
        crack=Math.max(0,Math.min(thickness-3,crack));
        boolean moraine=thickness<=5&&site.uphillSnowSupply()>.35
            &&noise(seed^0x12A0B9L,x/23.0,z/23.0)>.05;
        int snow=Math.max(1,Math.min(4,1+(int)Math.floor(3*cold*(1-.6*strain))));
        if(crack>0)snow=0;
        return new LandColumn(thickness,snow,crack,moraine,coverage);
    }
    /** Snow depth of a land column without a crevasse (the land profile zeroes it where a crevasse
     * opens). Audit R8 OI-03: a caller that removes the crevasse restores this depth. */
    public static int baseSnow(LandSite site) {
        Objects.requireNonNull(site);
        double cold=smooth(.50,.90,site.coldness()),strain=smooth(.12,.75,site.slope());
        return Math.max(1,Math.min(4,1+(int)Math.floor(3*cold*(1-.6*strain))));
    }
    /** Share of the land potential that comes from the broad ice cap rather than a valley tongue
     * (0..1). Audit R8 OI-02: a cap stands on its plateau, so the valley-fill limit must not apply to it. */
    public static double capShare(LandSite site) {
        Objects.requireNonNull(site);
        double cold=smooth(.50,.90,site.coldness()),high=smooth(115,185,site.height());
        double shelter=smooth(-.6,1.8,site.concavity());
        double supply=.15+.85*site.uphillSnowSupply();
        double tongue=cold*high*supply*(.25+.75*shelter);
        double cap=.72*smooth(.82,.98,site.coldness())*smooth(195,270,site.height())*(1-smooth(.35,.90,site.slope()));
        return cap<=0?0:smooth(0,1,(cap-tongue)/Math.max(1e-9,cap)*4);
    }
    /** Spacing of the crack-phase anchors (blocks). */
    static final int CRACK_CELL=48;
    private static void unitInput(double v){if(!Double.isFinite(v)||v<0||v>1)throw new IllegalArgumentException("Expected suitability 0..1");}
    private static double smooth(double a,double b,double v){double t=Math.max(0,Math.min(1,(v-a)/(b-a)));return Math.clamp(t*t*t*(t*(t*6-15)+10),0,1);}
    private static long hash(long seed,int x,int z){long v=seed+x*0x9E3779B97F4A7C15L+z*0xD1B54A32D192ED03L;v=(v^(v>>>30))*0xBF58476D1CE4E5B9L;v=(v^(v>>>27))*0x94D049BB133111EBL;return v^(v>>>31);}
    private static double unit(long v){return(v>>>11)*0x1.0p-53;}
    private static double random(long id,int salt){return unit(hash(id^0x759BA7E1L,salt,salt*31));}
    private static double noise(long seed,double x,double z){
        int ix=(int)Math.floor(x),iz=(int)Math.floor(z);double tx=smooth(0,1,x-ix),tz=smooth(0,1,z-iz);
        double a=2*unit(hash(seed,ix,iz))-1,b=2*unit(hash(seed,ix+1,iz))-1;
        double c=2*unit(hash(seed,ix,iz+1))-1,d=2*unit(hash(seed,ix+1,iz+1))-1;
        return(a+(b-a)*tx)*(1-tz)+(c+(d-c)*tx)*tz;
    }
}
