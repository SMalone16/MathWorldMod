package org.pawling.mathworld;
import org.junit.jupiter.api.Test;
import java.util.Set;
import static org.junit.jupiter.api.Assertions.*;
class RulesTest {
 @Test void campusBounds(){int cx=123,cz=-321,count=0;for(int x=cx-101;x<=cx+100;x++)for(int z=cz-101;z<=cz+100;z++)if(Rules.inCampus(x,z,cx,cz))count++;assertEquals(40000,count);assertTrue(Rules.inCampus(cx-100,cz+99,cx,cz));assertFalse(Rules.inCampus(cx+100,cz,cx,cz));assertFalse(Rules.inCampus(cx,cz-101,cx,cz));}
 @Test void perimeterGates(){int count=0;for(int offset=-100;offset<100;offset++)if(Rules.gateStart(offset)!=Integer.MIN_VALUE)count++;assertEquals(8,count);assertEquals(-50,Rules.gateStart(-47));assertEquals(50,Rules.gateStart(53));assertEquals(Integer.MIN_VALUE,Rules.gateStart(54));}
 @Test void feedback(){assertEquals(0,Rules.match(0,18));assertEquals(1,Rules.match(18,18));assertEquals(.5,Rules.match(9,18));assertEquals(.5,Rules.match(36,18));}
 @Test void fractions(){assertTrue(Rules.fraction(18,48,3,8));assertFalse(Rules.fraction(17,48,3,8));assertFalse(Rules.fraction(19,48,3,8));}
 @Test void darts(){assertEquals(12,Rules.hit(0,3).points());assertEquals(24,Rules.hit(0,7).points());assertEquals(0,Rules.hit(0,8).points());assertEquals(5,Rules.hit(1.5,2.6).number());assertEquals(61,Rules.scoreAfter(4,61,5));assertEquals(0,Rules.scoreAfter(4,61,4));}
 @Test void movement(){assertEquals(0,Rules.hungerCost(1.99));assertEquals(5,Rules.hungerCost(10));assertEquals(20,Rules.hungerCost(40));}
 @Test void connected(){assertTrue(Rules.connected(Set.of(new Rules.Cell(0,0,0),new Rules.Cell(1,0,0))));assertFalse(Rules.connected(Set.of(new Rules.Cell(0,0,0),new Rules.Cell(2,0,0))));}
}
