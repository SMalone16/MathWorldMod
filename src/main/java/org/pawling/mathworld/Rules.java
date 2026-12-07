package org.pawling.mathworld;
import java.util.*;
final class Rules {
    // Half-open bounds give exactly 200 columns on each axis, including the fence.
    static boolean inCampus(int x,int z,int cx,int cz){return (long)x-cx>=-100&&(long)x-cx<100&&(long)z-cz>=-100&&(long)z-cz<100;}
    static int gateStart(int offset){return offset>=-50&&offset<=-47?-50:offset>=50&&offset<=53?50:Integer.MIN_VALUE;}
    static double match(int actual,int target){return actual<=0||target<=0?0:(double)Math.min(actual,target)/Math.max(actual,target);}
    // Clockwise, starting at the top; deliberately non-sequential.
    static final int[] NUMBERS={12,5,9,1,8,3,11,6,2,10,4,7};
    record Hit(int number,int multiplier) { int points(){return number*multiplier;} }
    static Hit hit(double x,double y) {
        double r=Math.hypot(x,y);
        if(r>7.5) return new Hit(0,0);
        int sector=(int)Math.floor((Math.toDegrees(Math.atan2(x,y))+360+15)%360/30);
        return new Hit(NUMBERS[sector],r>=5.5?2:1);
    }
    static boolean fraction(int matching,int cells,int a,int b) {
        return cells>0 && b>0 && a>=0 && a<=b && matching>=0 && matching<=cells && (long)matching*b==(long)cells*a;
    }
    static int hungerCost(double distance){return (int)Math.floor(Math.max(0,distance)/2);}
    static int scoreAfter(int remaining,int turnStart,int points){return points>remaining?turnStart:remaining-points;}
    record Cell(int x,int y,int z) {
        List<Cell> neighbors(){return List.of(new Cell(x+1,y,z),new Cell(x-1,y,z),new Cell(x,y+1,z),new Cell(x,y-1,z),new Cell(x,y,z+1),new Cell(x,y,z-1));}
    }
    static boolean connected(Set<Cell> cells){
        if(cells.isEmpty())return false;
        Set<Cell> seen=new HashSet<>();Deque<Cell> queue=new ArrayDeque<>();
        Cell first=cells.iterator().next();seen.add(first);queue.add(first);
        while(!queue.isEmpty())for(Cell n:queue.remove().neighbors())if(cells.contains(n)&&seen.add(n))queue.add(n);
        return seen.size()==cells.size();
    }
}
