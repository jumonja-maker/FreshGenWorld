package dev.freshgenerator;

import dev.freshgenerator.core.GlacialIce;
import java.util.*;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GlacialIceTest {
    private static final GlacialIce.LandSite GOOD=new GlacialIce.LandSite(225,.30,1.8,.94,.95,.30,0);
    @Test void warmWaterAndDryOrShallowGroundCannotAcquireIcebergs(){
        for(int z=-512;z<=512;z+=16)for(int x=-512;x<=512;x+=16){
            for(double cold:new double[]{0,.1,.35})assertFalse(GlacialIce.ocean(42,x,z,63,-64,cold).present());
            for(int floor:new int[]{58,62,63,80,300})assertFalse(GlacialIce.ocean(42,x,z,63,floor,1).present());
        }
    }
    @Test void exposedMassesAlwaysHaveBoundedSolidUnderwaterKeels(){
        int present=0;
        for(int floor:new int[]{-64,-20,20,50})for(double cold:new double[]{.45,.7,1})
            for(int z=-768;z<=768;z+=16)for(int x=-768;x<=768;x+=16){
                var c=GlacialIce.ocean(37,x,z,63,floor,cold);if(!c.present())continue;present++;
                assertTrue(c.baseY()>=Math.max(-63,floor+1));assertTrue(c.baseY()<=61);
                assertTrue(c.topY()>=64&&c.topY()<=108);assertTrue(c.snowDepth()>=1&&c.snowDepth()<=3);
            }
        assertTrue(present>500);
    }
    @Test void worldCoordinateResultsDoNotDependOnTraversalOrParallelOrder(){
        var serial=IntStream.range(0,1200).mapToObj(i->GlacialIce.ocean(91,i*7-4200,31-i*3,63,-48,1)).toList();
        var parallel=IntStream.range(0,1200).parallel().mapToObj(i->GlacialIce.ocean(91,i*7-4200,31-i*3,63,-48,1)).toList();
        assertEquals(serial,parallel);
        for(int i=1199;i>=0;i--)assertEquals(serial.get(i),GlacialIce.ocean(91,i*7-4200,31-i*3,63,-48,1));
        var land=IntStream.range(0,800).mapToObj(i->GlacialIce.land(18,i-400,47,GOOD)).toList();
        assertEquals(land,IntStream.range(0,800).parallel().mapToObj(i->GlacialIce.land(18,i-400,47,GOOD)).toList());
    }
    @Test void signedChunkAndObjectCellEdgesDoNotConcentrateIceCutsOrBreakKeels(){
        // Compare one-block differences across actual chunk/object-cell edges
        // against nearby interior differences. A misplaced cell-relative origin
        // or truncating division at negative coordinates would concentrate cuts
        // at these edges, even if repeated samples remained deterministic.
        for(int cell:new int[]{16,48,192,384}){
            long edgeEnergy=0,insideEnergy=0;int edgeOutlines=0,insideOutlines=0,connectedPairs=0;
            for(long seed:new long[]{42,-3356723558182187063L,91,37,0,8173})
            for(int boundary=-4;boundary<=4;boundary++)for(int axis=0;axis<2;axis++)for(int offset=0;offset<=1;offset++)
            // Bergs drift in fields since audit 01.12 (fewer in open water): a longer stretch along each seam keeps the
            // sample as large as before.
            for(int along=-2304;along<=2304;along+=7){
                // Both sides matter: truncation toward zero changes its cell
                // just AFTER a negative multiple, unlike floor division.
                int seam=boundary*cell+offset;
                var a=GlacialIce.ocean(seed,axis==0?seam-1:along,axis==0?along:seam-1,63,-55,1);
                var b=GlacialIce.ocean(seed,axis==0?seam:along,axis==0?along:seam,63,-55,1);
                var c=GlacialIce.ocean(seed,axis==0?seam-8:along,axis==0?along:seam-8,63,-55,1);
                var d=GlacialIce.ocean(seed,axis==0?seam-7:along,axis==0?along:seam-7,63,-55,1);
                edgeEnergy+=Math.abs((a.present()?a.topY():63)-(b.present()?b.topY():63));
                insideEnergy+=Math.abs((c.present()?c.topY():63)-(d.present()?d.topY():63));
                if(a.present()!=b.present())edgeOutlines++;
                if(c.present()!=d.present())insideOutlines++;
                if(a.present()&&b.present()){
                    connectedPairs++;
                    // Face-adjacent columns overlap through the underwater keel,
                    // rather than becoming two detached, above-water caps.
                    assertTrue(Math.max(a.baseY(),b.baseY())<=61);
                    assertTrue(Math.min(a.topY(),b.topY())>=64);
                }
            }
            assertTrue(connectedPairs>1000,"Insufficient cross-edge ice coverage at cell "+cell);
            assertTrue(insideEnergy>0&&insideOutlines>0);
            // Fixed seeds make this a reproducible spatial-regression check,
            // not a claim that individual natural outlines must be smooth.
            assertTrue(edgeEnergy<insideEnergy*1.3,"Height cuts concentrate at cell "+cell);
            assertTrue(edgeOutlines<insideOutlines*1.3,"Outlines concentrate at cell "+cell);
        }
    }
    /** Audit 01.12: bergs dotted the cold sea evenly, all of one size. They drift in fields now: windows of 512 blocks
     * differ strongly in their ice, and some hold almost none. */
    @Test void bergsDriftInFieldsInsteadOfAnEvenDotting(){
        int[] counts=new int[64];int k=0;
        for(int wz=0;wz<8;wz++)for(int wx=0;wx<8;wx++){
            int n=0;
            for(int z=0;z<512;z+=8)for(int x=0;x<512;x+=8)
                if(GlacialIce.ocean(42,wx*512+x-2048,wz*512+z-2048,63,-55,1).present())n++;
            counts[k++]=n;
        }
        double mean=java.util.Arrays.stream(counts).average().orElse(0),var=0;
        for(int c:counts)var+=(c-mean)*(c-mean);
        double cv=Math.sqrt(var/counts.length)/mean;
        int sparse=(int)java.util.Arrays.stream(counts).filter(c->c<mean*.35).count();
        assertTrue(mean>20,"no ice: "+mean);
        assertTrue(cv>.45,"bergs dotted evenly: coefficient of variation "+cv);
        assertTrue(sparse>=4,"no open water between the drift fields: "+sparse);
    }
    @Test void sampledIceFieldHasManySmallFormsAndRarerHighMassifs(){
        int small=0,large=0,peak=0;Set<Integer> heights=new HashSet<>(),drafts=new HashSet<>();
        for(int z=-1536;z<=1536;z+=8)for(int x=-1536;x<=1536;x+=8){
            var c=GlacialIce.ocean(42,x,z,63,-55,1);if(!c.present())continue;
            int h=c.topY()-63;if(h<10)small++;if(h>=15)large++;
            heights.add(h);drafts.add(63-c.baseY());peak=Math.max(peak,h);
        }
        assertTrue(small>large*2&&large>50);assertTrue(peak>=35&&peak<=45);
        assertTrue(heights.size()>25&&drafts.size()>30);
    }
    @Test void largeMassifHasConnectedCoreAcrossChunksAndUnequalProfiles(){
        // Find a large form, then independently audit it densely at block scale.
        int px=0,pz=0,peak=0;
        for(int z=-1536;z<=1536;z+=8)for(int x=-1536;x<=1536;x+=8){
            int top=GlacialIce.ocean(42,x,z,63,-55,1).topY();
            if(top>peak){peak=top;px=x;pz=z;}
        }
        assertTrue(peak>=98);
        int side=145,x0=px-side/2,z0=pz-side/2;var cols=new GlacialIce.OceanColumn[side*side];
        for(int z=0;z<side;z++)for(int x=0;x<side;x++)cols[z*side+x]=GlacialIce.ocean(42,x0+x,z0+z,63,-55,1);
        int start=(pz-z0)*side+px-x0;assertTrue(cols[start].topY()>=98);
        boolean[] seen=new boolean[cols.length];ArrayDeque<Integer> q=new ArrayDeque<>();q.add(start);seen[start]=true;
        int count=0,minX=side,minZ=side,maxX=0,maxZ=0,unequal=0;
        while(!q.isEmpty()){
            int i=q.remove(),x=i%side,z=i/side;var c=cols[i];count++;
            minX=Math.min(minX,x);maxX=Math.max(maxX,x);minZ=Math.min(minZ,z);maxZ=Math.max(maxZ,z);
            assertTrue(c.baseY()<63&&c.topY()>63); // Every column overlaps at the waterline.
            for(int[] d:new int[][]{{1,0},{-1,0},{0,1},{0,-1}}){
                int nx=x+d[0],nz=z+d[1];if(nx<0||nz<0||nx>=side||nz>=side)continue;
                int ni=nz*side+nx;if(!seen[ni]&&cols[ni].present()){seen[ni]=true;q.add(ni);}
            }
            int reflected=z*side+(side-1-x);if(cols[reflected].present()&&cols[reflected].topY()!=c.topY())unequal++;
        }
        assertTrue(count>1500&&count<11000);assertTrue(maxX-minX>=40&&maxZ-minZ>=40);
        assertTrue(maxX-minX<=125&&maxZ-minZ<=125);assertTrue(unequal>100);
        assertTrue(Math.floorDiv(x0+maxX,16)-Math.floorDiv(x0+minX,16)>=3);
    }
    @Test void landAccumulationRespondsToShelterSupplyAndColdInsteadOfBlanketingEveryMountain(){
        int protectedIce=0,exposedIce=0,steepIce=0,warmIce=0,unsupplied=0,iceCap=0;
        for(int x=-400;x<400;x+=7){
            protectedIce+=GlacialIce.land(42,x,31,GOOD).thickness();
            exposedIce+=GlacialIce.land(42,x,31,new GlacialIce.LandSite(225,.30,-1,.94,.95)).thickness();
            steepIce+=GlacialIce.land(42,x,31,new GlacialIce.LandSite(225,1.6,1.8,.94,.95)).thickness();
            warmIce+=GlacialIce.land(42,x,31,new GlacialIce.LandSite(225,.30,1.8,.40,.95)).thickness();
            unsupplied+=GlacialIce.land(42,x,31,new GlacialIce.LandSite(225,.30,1.8,.94,0)).thickness();
            iceCap+=GlacialIce.land(42,x,31,new GlacialIce.LandSite(280,.15,0,1,0)).thickness();
        }
        assertTrue(protectedIce>exposedIce*2&&protectedIce>unsupplied*2);
        assertEquals(0,steepIce);assertEquals(0,warmIce);assertTrue(iceCap>1000);
    }
    @Test void glacierRimsThinGraduallyAndIceStaysBelowBuildLimit(){
        int previous=0,transitions=0;
        for(double concavity=-.6;concavity<1.81;concavity+=.025){
            var c=GlacialIce.land(42,137,31,new GlacialIce.LandSite(225,.3,concavity,.94,.95));
            assertTrue(c.thickness()>=previous&&c.thickness()-previous<=2);
            if(c.thickness()>0&&c.thickness()<28)transitions++;previous=c.thickness();
            assertTrue(c.coverage()>=0&&c.coverage()<=1);
        }
        assertTrue(transitions>15);
        for(int height:new int[]{300,310,318,319,330})assertTrue(GlacialIce.land(42,17,31,new GlacialIce.LandSite(height,.1,2,1,1)).thickness()<=Math.max(0,319-height));
    }
    @Test void crevassesRunAcrossLocalFlowAndKeepBasalIceWithoutSnowBridges(){
        for(int rotation=0;rotation<2;rotation++){
            long xEnergy=0,zEnergy=0;int cracks=0;
            var site=new GlacialIce.LandSite(225,.45,1.8,.95,1,rotation==0?.45:0,rotation==0?0:.45);
            for(int z=-64;z<64;z++)for(int x=-64;x<64;x++){
                var a=GlacialIce.land(42,x,z,site);int d=a.crevasseDepth();
                xEnergy+=Math.abs(d-GlacialIce.land(42,x+1,z,site).crevasseDepth());
                zEnergy+=Math.abs(d-GlacialIce.land(42,x,z+1,site).crevasseDepth());
                if(d>0){cracks++;assertTrue(a.thickness()-d>=3);assertEquals(0,a.snowDepth());}
            }
            assertTrue(cracks>100);
            if(rotation==0)assertTrue(xEnergy>zEnergy*2);else assertTrue(zEnergy>xEnergy*2);
        }
    }
    @Test void crevassePatternDoesNotDependOnTheDistanceFromTheOrigin(){
        // Realism audit 0.9.2 (X/Y/Z): with the phase measured from the world origin, turning the flow by
        // 1e-6 rad changed 21.8% of the crevasse depths near X29999000 and none near the origin.
        for(int offset:new int[]{0,8192,1_000_000,29_999_000}){
            int changed=0,cracks=0;
            for(int z=-48;z<48;z++)for(int x=-48;x<48;x++){
                double a=.45,turn=1e-6;
                var s1=new GlacialIce.LandSite(225,.45,1.8,.95,1,a,0);
                var s2=new GlacialIce.LandSite(225,.45,1.8,.95,1,a*Math.cos(turn),a*Math.sin(turn));
                int d1=GlacialIce.land(42,offset+x,z,s1).crevasseDepth(),d2=GlacialIce.land(42,offset+x,z,s2).crevasseDepth();
                if(d1!=d2)changed++;if(d1>0)cracks++;
            }
            assertTrue(changed<=2,"offset "+offset+": "+changed+" crevasse depths changed by a 1e-6 rad turn");
            assertTrue(cracks>40,"crevasses still form at offset "+offset+": "+cracks);
        }
    }
    @Test void crevasseStatisticsDoNotDependOnThePositionInTheAnchorGrid(){
        // Updated realism audit GU-01: blended thresholded masks gave any crack 8.6% at an anchor and 22% at a cell
        // centre, depth >= 5 5.1% / 0.3%. Same site, many seeds and angles: node and centre now match.
        int[] any=new int[2],deep=new int[2];int n=0;
        for(long seed=1;seed<=600;seed++)for(int k=0;k<12;k++){
            double angle=k*Math.PI/6,gx=.45*Math.cos(angle),gz=.45*Math.sin(angle);
            var site=new GlacialIce.LandSite(225,.45,1.8,.95,1,gx,gz);
            int cx=(int)(seed*7919%200-100)*48,cz=(int)(seed*104729%200-100)*48;
            int[] at={GlacialIce.land(seed,cx,cz,site).crevasseDepth(),GlacialIce.land(seed,cx+48/2,cz+48/2,site).crevasseDepth()};
            for(int i=0;i<2;i++){if(at[i]>0)any[i]++;if(at[i]>=5)deep[i]++;}
            n++;
        }
        double anyNode=any[0]/(double)n,anyCentre=any[1]/(double)n,deepNode=deep[0]/(double)n,deepCentre=deep[1]/(double)n;
        assertEquals(anyNode,anyCentre,.03,"any crack: node "+anyNode+" centre "+anyCentre);
        assertEquals(deepNode,deepCentre,.02,"deep crack: node "+deepNode+" centre "+deepCentre);
        assertTrue(anyNode>.03,"crevasses still form: "+anyNode);
    }
    @Test void flowDirectionTurnsSmoothlyAtTheSlopeThreshold(){
        // Updated realism audit GU-02: |gradient| 0.02 +- 1e-12 changed crevasse depths by up to two blocks.
        int changed=0;
        for(int z=-96;z<96;z++)for(int x=-96;x<96;x++){
            var below=new GlacialIce.LandSite(225,.45,1.8,.95,1,.02-1e-12,0);var above=new GlacialIce.LandSite(225,.45,1.8,.95,1,.02+1e-12,0);
            if(GlacialIce.land(42,x,z,below).crevasseDepth()!=GlacialIce.land(42,x,z,above).crevasseDepth())changed++;
        }
        assertTrue(changed<=2,changed+" depths changed across the threshold");
    }
    @Test void capShareAndBaseSnowSupportTheCallerLimits(){
        // Audit R8 OI-02: a flat cold plateau is a cap, a supplied sheltered valley a tongue.
        var plateau=new GlacialIce.LandSite(250,0,0,1,0);
        assertTrue(GlacialIce.capShare(plateau)>.99,"flat plateau is an ice cap");
        assertEquals(0,GlacialIce.capShare(new GlacialIce.LandSite(170,.3,1.8,.94,.95)),1e-9,"low valley tongue (no cap branch)");
        // Audit R8 OI-03: where no crevasse opens, the restored snow is exactly the profile snow.
        for(int x=-300;x<300;x++){
            var site=new GlacialIce.LandSite(225,.3,1.8,.94,.95);var c=GlacialIce.land(42,x,31,site);
            if(c.thickness()>0&&c.crevasseDepth()==0)assertEquals(c.snowDepth(),GlacialIce.baseSnow(site));
        }
    }
    @Test void invalidPhysicalInputsAreRejected(){
        assertThrows(IllegalArgumentException.class,()->GlacialIce.ocean(1,0,0,63,-64,Double.NaN));
        assertThrows(IllegalArgumentException.class,()->GlacialIce.ocean(1,0,0,63,-64,1.1));
        assertThrows(IllegalArgumentException.class,()->new GlacialIce.LandSite(200,-.1,0,.9,1));
        assertThrows(IllegalArgumentException.class,()->new GlacialIce.LandSite(200,.1,0,.9,1,Double.NaN,0));
        assertThrows(NullPointerException.class,()->GlacialIce.land(1,0,0,null));
    }
    @Test void keelClearanceGrowsContinuouslyWithTheWaterDepth(){
        // Code audit 01.12 (06 2.5): aground up to 12 blocks of water, 8 blocks clear from 24, no step at the 16-block isobath
        // (before: aground at 15 blocks of water, 8 blocks up at 16 - a 7-block step on the underside of a berg).
        assertEquals(1,GlacialIce.keelClearance(5),1e-12);assertEquals(1,GlacialIce.keelClearance(12),1e-12);
        assertEquals(8,GlacialIce.keelClearance(24),1e-12);assertEquals(10,GlacialIce.keelClearance(50),1e-12);
        double previous=GlacialIce.keelClearance(0);
        for(int water=1;water<=120;water++){
            double c=GlacialIce.keelClearance(water);
            assertTrue(c>=previous-1e-12,"never less clearance in deeper water: "+water);
            assertTrue(c-previous<=1.25,"no step at "+water+": "+previous+" -> "+c);
            previous=c;
        }
        // The underside of the deepest bergs over a floor one block deeper moves by at most two blocks, and floating
        // bergs over deep water keep their clearance.
        int columns=0;
        for(int z=-768;z<=768;z+=8)for(int x=-768;x<=768;x+=8){
            var deep=GlacialIce.ocean(37,x,z,63,-64,1);if(!deep.present()||deep.baseY()>40)continue;
            columns++;
            int previousBase=Integer.MIN_VALUE;
            for(int floor=55;floor>=0;floor--){
                var c=GlacialIce.ocean(37,x,z,63,floor,1);if(!c.present())continue;
                int water=63-floor;
                assertTrue(c.baseY()>=floor+1,"never into the floor");
                if(water>=24)assertTrue(c.baseY()>=floor+8,"floats over deep water: floor "+floor+" base "+c.baseY());
                if(previousBase!=Integer.MIN_VALUE)assertTrue(Math.abs(c.baseY()-previousBase)<=2,"continuous underside at floor "+floor+": "+previousBase+" -> "+c.baseY());
                previousBase=c.baseY();
            }
        }
        assertTrue(columns>50,"columns "+columns);
    }
}
