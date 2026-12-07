package org.pawling.mathworld;

import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.boss.*;
import org.bukkit.block.Sign;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.block.data.type.Door;
import org.bukkit.command.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class MathWorld extends JavaPlugin implements Listener, CommandExecutor {
    enum Kind { GEOMETRY, FRACTIONS, SURVIVAL, DARTS }
    private int Y,cx,cz;
    private final Set<UUID> departing=new HashSet<>();
    private final Map<UUID,List<BossBar>> huds=new HashMap<>();
    private final Map<UUID,Map<Integer,Runnable>> menus=new HashMap<>();
    private static final String CONTROLS="MathWorld Controls", SUPPLY_MENU="MathWorld Supplies";
    private record Hud(String objective,String progress,String detail,double fraction){}
    static final List<Material> SUPPLIES=List.of(Material.STONE,Material.COBBLESTONE,Material.DIRT,Material.SANDSTONE,Material.BRICKS,Material.STONE_BRICKS,Material.OAK_PLANKS,Material.SPRUCE_PLANKS,Material.BIRCH_PLANKS,Material.OAK_LOG,Material.GLASS,Material.WHITE_WOOL,Material.RED_WOOL,Material.BLUE_WOOL,Material.GREEN_WOOL,Material.YELLOW_WOOL,Material.ORANGE_WOOL,Material.PURPLE_WOOL,Material.BLACK_WOOL,Material.PINK_WOOL,Material.LIME_WOOL,Material.CYAN_WOOL,Material.LIGHT_BLUE_WOOL,Material.GRAY_WOOL,Material.LIGHT_GRAY_WOOL,Material.BROWN_WOOL,Material.MAGENTA_WOOL);
    private World world;
    private InventoryVault vault;
    private Path pointsFile;
    private YamlConfiguration ledger;
    private boolean ready=false;
    private final Set<UUID> active=new HashSet<>(), transit=new HashSet<>();
    private final Map<UUID,Plot> membership=new HashMap<>();
    private final List<Plot> plots=new ArrayList<>();
    private final Random random=new Random();
    private final Map<UUID,Shot> shots=new HashMap<>();
    private record Shot(Plot plot,UUID player,long launched,Arrow arrow){}
    private record Request(UUID player,long expires){}
    private final class Plot {
        final int id,x,z;final Kind kind;final Material color;
        final Map<Rules.Cell,Material> changes=new HashMap<>();
        final Set<Rules.Cell> built=new LinkedHashSet<>();
        final Set<Rules.Cell> harvested=new HashSet<>();
        final LinkedHashSet<UUID> members=new LinkedHashSet<>();
        final Map<UUID,Request> requests=new HashMap<>();
        final Map<UUID,Double> distance=new HashMap<>();
        final Map<UUID,Integer> scores=new LinkedHashMap<>();
        UUID host,attempt,turn;long activity,deadline,lobbyUntil;int area,volume,numerator,denominator,woodRatio,throwsLeft,turnStart;
        boolean started,competitive,finished;
        String lastHit="";
        Plot(int id,int x,int z,Kind kind){this.id=id;this.x=x;this.z=z;this.kind=kind;color=switch(kind){case GEOMETRY->Material.BLUE_WOOL;case FRACTIONS->Material.PURPLE_WOOL;case SURVIVAL->Material.GREEN_WOOL;case DARTS->Material.RED_WOOL;};}
        boolean contains(Location l){return l.getWorld()==world&&l.getBlockX()>=x-10&&l.getBlockX()<=x+10&&l.getBlockZ()>=z-14&&l.getBlockZ()<=z+14;}
        boolean entrance(Location l){return Math.abs(l.getBlockX()-x)<=1&&l.getBlockZ()==z+14&&Math.abs(l.getY()-(Y+1))<1.5;}
        Location inside(){return new Location(world,x+.5,Y+1,z+12.5);}
        Location outside(){return new Location(world,x+.5,Y+1,z+17.5);}
        boolean editable(Block b){int dx=b.getX()-x,dz=b.getZ()-z,dy=b.getY()-Y;
            if(kind==Kind.FRACTIONS)return dx>=-4&&dx<=3&&dz>=-3&&dz<=2&&dy==1;
            if(kind==Kind.GEOMETRY)return Math.abs(dx)<=7&&Math.abs(dz)<=7&&dy>=1&&dy<=8;
            if(kind==Kind.SURVIVAL)return Math.abs(dx)<=7&&Math.abs(dz)<=9&&dy>=1&&dy<=7;
            return false;}
        String task(){return switch(kind){
            case GEOMETRY->"Solid rectangular prism: base "+area+" | volume "+volume;
            case FRACTIONS->"Fill "+numerator+"/"+denominator+" of 48 cells with blue wool";
            case SURVIVAL->"Closed shelter: at least "+woodRatio+"/4 wood, crafting table + furnace";
            case DARTS->"Darts: exact "+getConfig().getInt("dart-target",61)+" points; 3 throws per turn";};}
    }
    @Override public void onEnable(){
        saveDefaultConfig();
        try{Files.createDirectories(getDataFolder().toPath());vault=new InventoryVault(getDataFolder().toPath().resolve("vault"));
            pointsFile=getDataFolder().toPath().resolve("points.yml");ledger=new YamlConfiguration();if(Files.exists(pointsFile))ledger.load(pointsFile.toFile());
        }catch(Exception e){getLogger().severe("Cannot open MathWorld storage: "+e);getServer().getPluginManager().disablePlugin(this);return;}
        // The primary overworld is the campus; persist its original spawn anchor so
        // restarts do not shift the campus after we move the spawn to the plaza.
        world=Bukkit.getWorlds().getFirst();
        if(!getConfig().contains("campus.x")){
            Location spawn=world.getSpawnLocation();
            cx=spawn.getBlockX();cz=spawn.getBlockZ();
            Y=Math.max(world.getMinHeight()+1,Math.min(world.getMaxHeight()-20,surface(cx,cz)));
            getConfig().set("campus.x",cx);getConfig().set("campus.z",cz);getConfig().set("campus.y",Y);saveConfig();
        }else{
            cx=getConfig().getInt("campus.x");cz=getConfig().getInt("campus.z");Y=getConfig().getInt("campus.y");
        }
        world.setGameRule(GameRules.PVP,false);
        world.setGameRule(GameRules.SPAWN_MOBS,true);
        world.setGameRule(GameRules.SPAWN_MONSTERS,true);
        if(world.getDifficulty()==Difficulty.PEACEFUL)world.setDifficulty(Difficulty.NORMAL);
        world.setGameRule(GameRules.RESPAWN_RADIUS,0);
        getServer().getPluginManager().registerEvents(this,this);Objects.requireNonNull(getCommand("math")).setExecutor(this);
        getCommand("math").setTabCompleter((sender,command,alias,args)->args.length==1&&"spawn".startsWith(args[0].toLowerCase(Locale.ROOT))?List.of("spawn"):List.of());
        int id=0;for(int z:new int[]{-48,48})for(int x:new int[]{-75,-25,25,75})plots.add(new Plot(++id,cx+x,cz+z,Kind.values()[(id-1)%4]));
        generate();getServer().getScheduler().runTaskTimer(this,this::tick,20,20);
        for(Player p:Bukkit.getOnlinePlayers())recover(p);
    }
    @Override public void onDisable(){if(vault!=null)for(Player p:new ArrayList<>(Bukkit.getOnlinePlayers()))if(vault.has(p))exitZone(p);for(List<BossBar> bars:huds.values())bars.forEach(BossBar::removeAll);huds.clear();}
    private void set(int x,int y,int z,Material m){world.getBlockAt(x,y,z).setType(m,false);}
    private int surface(int x,int z){
        int y=world.getHighestBlockYAt(x,z,HeightMap.MOTION_BLOCKING_NO_LEAVES);
        while(y>world.getMinHeight()&&(world.getBlockAt(x,y,z).getType()==Material.OAK_FENCE||world.getBlockAt(x,y,z).getType()==Material.OAK_FENCE_GATE))y--;
        return y;
    }
    private void pad(int x,int z,int y,Material floor){
        int top=surface(x,z);
        for(int h=top+1;h<y;h++)set(x,h,z,Material.STONE);
        for(int h=y+1;h<=top;h++)set(x,h,z,Material.AIR);
        set(x,y,z,floor);
    }
    private Location lobby(){return new Location(world,cx+.5,Y+1,cz+6.5);}
    private boolean perimeter(int x,int z){
        return x>=cx-100&&x<cx+100&&z>=cz-100&&z<cz+100&&(x==cx-100||x==cx+99||z==cz-100||z==cz+99);
    }
    // Two groups of four gates on each edge: 8 entrances, 32 gate blocks.
    private int gateStart(int offset){return Rules.gateStart(offset);}
    private void fenceColumn(int x,int z){
        boolean horizontal=z==cz-100||z==cz+99;
        int offset=horizontal?x-cx:z-cz, start=gateStart(offset);
        if(start!=Integer.MIN_VALUE){
            int gx=horizontal?cx+start:x,gz=horizontal?z:cz+start;
            int y=surface(gx,gz);
            // A level four-wide threshold and a short approach on both sides.
            for(int d=-1;d<=1;d++)pad(horizontal?x:x+d,horizontal?z+d:z,y,Material.STONE_BRICKS);
            world.getBlockAt(x,y+1,z).setType(Material.OAK_FENCE_GATE,true);
            Block b=world.getBlockAt(x,y+1,z);
            if(b.getBlockData() instanceof org.bukkit.block.data.type.Gate g){g.setFacing(horizontal?BlockFace.NORTH:BlockFace.EAST);b.setBlockData(g,true);}
        }else{
            int y=surface(x,z), high=y;
            for(int d:new int[]{-1,1}){
                int nx=horizontal?x+d:x,nz=horizontal?z:z+d;
                if(perimeter(nx,nz))high=Math.max(high,surface(nx,nz));
            }
            for(int h=y+1;h<=Math.min(world.getMaxHeight()-1,high+1);h++)world.getBlockAt(x,h,z).setType(Material.OAK_FENCE,true);
        }
    }
    private void gate(Block b){
        boolean horizontal=b.getZ()==cz-100||b.getZ()==cz+99;
        int start=gateStart(horizontal?b.getX()-cx:b.getZ()-cz);
        if(start==Integer.MIN_VALUE||!(b.getBlockData() instanceof org.bukkit.block.data.type.Gate clicked))return;
        boolean open=!clicked.isOpen();List<Block> group=new ArrayList<>();
        for(int i=0;i<4;i++){
            Block part=world.getBlockAt(horizontal?cx+start+i:b.getX(),b.getY(),horizontal?b.getZ():cz+start+i);
            if(part.getBlockData() instanceof org.bukkit.block.data.type.Gate g){g.setOpen(open);part.setBlockData(g,false);group.add(part);}
        }
        if(open)getServer().getScheduler().runTaskLater(this,()->{for(Block part:group)if(part.getBlockData() instanceof org.bukkit.block.data.type.Gate g){g.setOpen(false);part.setBlockData(g,false);}},80L);
    }
    private void generate(){
        boolean first=!getConfig().getBoolean("campus.built",false);
        if(first){
            // Only the plaza, challenge footprints and gate approaches are graded.
            for(int x=cx-16;x<=cx+16;x++)for(int z=cz-12;z<=cz+12;z++)pad(x,z,Y,Material.STONE_BRICKS);
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)set(cx+x,Y+1,cz+z,Material.IRON_BLOCK);
            set(cx,Y+2,cz,Material.BEACON);
            for(int x=7;x<=15;x++)for(int z=-4;z<=4;z++){
                set(cx+x,Y,cz+z,Material.OAK_PLANKS);set(cx+x,Y+4,cz+z,Material.OAK_PLANKS);
                if(x==7||x==15||Math.abs(z)==4)for(int y=1;y<=3;y++)set(cx+x,Y+y,cz+z,Material.OAK_PLANKS);
            }
            set(cx+11,Y+1,cz+4,Material.AIR);set(cx+11,Y+2,cz+4,Material.AIR);
            set(cx+12,Y+2,cz+4,Material.OAK_PLANKS);button(cx+12,Y+2,cz+5);
            sign(cx+11,Y+3,cz+5,"Supply shed","Press button",BlockFace.SOUTH);
            sign(cx-5,Y+1,cz+5,"MATH WORLD","Safe lobby",BlockFace.SOUTH);
            sign(cx-5,Y+1,cz-5,"North challenges","Follow colors",BlockFace.SOUTH);
            sign(cx+5,Y+1,cz+9,"South challenges","Follow colors",BlockFace.NORTH);
        }
        world.setSpawnLocation(cx,Y+1,cz+6);
        List<int[]> boundary=new ArrayList<>();
        if(first){
            for(int x=cx-100;x<cx+100;x++){boundary.add(new int[]{x,cz-100});boundary.add(new int[]{x,cz+99});}
            for(int z=cz-99;z<cz+99;z++){boundary.add(new int[]{cx-100,z});boundary.add(new int[]{cx+99,z});}
        }
        // Accessible three-block-wide paths, leaving the rest of the landscape untouched.
        List<int[]> paths=new ArrayList<>();
        if(first){for(int z=cz-31;z<=cz+65;z++)for(int dx=-1;dx<=1;dx++)if(Math.abs(z-cz)>12)paths.add(new int[]{cx+dx,z});
            for(int dz:new int[]{-31,65})for(int x=cx-75;x<=cx+75;x++)for(int k=-1;k<=1;k++)paths.add(new int[]{x,cz+dz+k});}
        final int[] index={0},pathIndex={0},plotIndex={0};
        getServer().getScheduler().runTaskTimer(this,task->{
            if(index[0]<boundary.size()){
                int limit=Math.min(boundary.size(),index[0]+64);
                for(;index[0]<limit;index[0]++){int[] p=boundary.get(index[0]);fenceColumn(p[0],p[1]);}
                return;
            }
            if(pathIndex[0]<paths.size()){
                int limit=Math.min(paths.size(),pathIndex[0]+96);
                for(;pathIndex[0]<limit;pathIndex[0]++){int[] p=paths.get(pathIndex[0]);pad(p[0],p[1],Y,Material.STONE_BRICKS);}
                return;
            }
            if(plotIndex[0]<plots.size()){
                Plot a=plots.get(plotIndex[0]++);
                if(first)for(int x=a.x-10;x<=a.x+10;x++)for(int z=a.z-14;z<=a.z+18;z++)pad(x,z,Y,Material.SMOOTH_STONE);
                resetTerrain(a);sign(a.x-2,Y+2,a.z+16,a.kind.name(),"Plot "+a.id,BlockFace.SOUTH);
                return;
            }
            task.cancel();ready=true;getConfig().set("campus.built",true);saveConfig();
            getLogger().info("MathWorld spawn campus ready (8 plots, 8 gates).");
        },1,1);
    }
    private void button(int x,int y,int z){set(x,y,z,Material.STONE_BUTTON);var b=world.getBlockAt(x,y,z);if(b.getBlockData() instanceof org.bukkit.block.data.type.Switch d){d.setAttachedFace(org.bukkit.block.data.FaceAttachable.AttachedFace.WALL);d.setFacing(BlockFace.SOUTH);b.setBlockData(d,false);}}
    private void sign(int x,int y,int z,String first,String second,BlockFace facing){
        // Standing sign with its own support; labels stay visible to legacy clients.
        set(x,y-1,z,Material.STONE_BRICKS);set(x,y,z,Material.OAK_SIGN);
        Block b=world.getBlockAt(x,y,z);if(b.getBlockData() instanceof org.bukkit.block.data.Rotatable r){r.setRotation(facing);b.setBlockData(r,false);}
        if(b.getState() instanceof Sign s){s.setLine(0,first);s.setLine(1,second);s.update(true,false);}
    }
    private void resetTerrain(Plot a){
        for(int dx=-10;dx<=10;dx++)for(int dz=-14;dz<=14;dz++){
            boolean edge=Math.abs(dx)==10||Math.abs(dz)==14;
            set(a.x+dx,Y,a.z+dz,edge?a.color:Material.SMOOTH_STONE);
            for(int h=1;h<=17;h++)set(a.x+dx,Y+h,a.z+dz,Material.AIR);
        }
        // Doorbell is outside the entrance; the face points toward approaching players.
        set(a.x+2,Y+1,a.z+16,a.color);set(a.x+2,Y+2,a.z+16,a.color);button(a.x+2,Y+2,a.z+17);
        if(a.kind==Kind.FRACTIONS)for(int x=-4;x<=3;x++)for(int z=-3;z<=2;z++)set(a.x+x,Y,a.z+z,Material.WHITE_WOOL);
        if(a.kind==Kind.SURVIVAL){
            // Compact accessible resource clusters. Two variants, both with generous block supply.
            int side=a.id<=4?-1:1;
            for(int z=5;z<=8;z++)for(int h=1;h<=3;h++){set(a.x+side*3,Y+h,a.z+z,Material.OAK_LOG);set(a.x+side*4,Y+h,a.z+z,Material.OAK_LOG);}
            for(int z=5;z<=8;z++)for(int h=1;h<=2;h++){set(a.x-side*3,Y+h,a.z+z,Material.COBBLESTONE);set(a.x-side*4,Y+h,a.z+z,Material.COBBLESTONE);}
        }
        if(a.kind==Kind.DARTS){
            int cz=a.z-12,cy=Y+9;
            for(int dx=-9;dx<=9;dx++)for(int dy=-8;dy<=8;dy++){
                Rules.Hit hit=Rules.hit(dx,dy);
                Material m=hit.points()==0?Material.GRAY_WOOL:hit.multiplier()==2?(hit.number()%2==0?Material.RED_WOOL:Material.GREEN_WOOL):(hit.number()%2==0?Material.WHITE_WOOL:Material.BLACK_WOOL);
                set(a.x+dx,cy+dy,cz,m);
            }
            for(int i=0;i<12;i++){
                double angle=Math.toRadians(i*30);int dx=(int)Math.round(8.5*Math.sin(angle)),dy=(int)Math.round(8.5*Math.cos(angle));
                // Wall signs on outer backing. Labels do not change scoring cells.
                set(a.x+dx,cy+dy,cz,Material.GRAY_WOOL);set(a.x+dx,cy+dy,cz+1,Material.OAK_WALL_SIGN);
                Block b=world.getBlockAt(a.x+dx,cy+dy,cz+1);
                if(b.getBlockData() instanceof Directional d){d.setFacing(BlockFace.SOUTH);b.setBlockData(d,false);}
                if(b.getState() instanceof Sign s){s.setLine(0,Integer.toString(Rules.NUMBERS[i]));s.update(true,false);}
            }
            for(int dx=-4;dx<=4;dx++)set(a.x+dx,Y,a.z+8,Material.YELLOW_WOOL);
        }
        set(a.x+8,Y+1,a.z+10,a.color);set(a.x+8,Y+2,a.z+10,a.color);
        button(a.x+8,Y+2,a.z+11);sign(a.x+9,Y+1,a.z+11,"CONTROLS","Right click",BlockFace.SOUTH);
        a.changes.clear();a.built.clear();a.harvested.clear();
    }
    private boolean inWorld(Location l){return l!=null&&l.getWorld()==world;}
    private boolean hub(Location l){return inWorld(l)&&Rules.inCampus(l.getBlockX(),l.getBlockZ(),cx,cz);}
    private Plot plot(Location l){for(Plot a:plots)if(a.contains(l))return a;return null;}
    private Rules.Cell cell(Block b){return new Rules.Cell(b.getX(),b.getY(),b.getZ());}
    private Block block(Rules.Cell c){return world.getBlockAt(c.x(),c.y(),c.z());}
    private void msg(Player p,String s){p.sendActionBar(Component.text(s));}
    private void team(Plot a,String s){for(UUID id:a.members){Player p=Bukkit.getPlayer(id);if(p!=null)msg(p,s);}}
    private boolean teleport(Player p,Location l){transit.add(p.getUniqueId());try{return p.teleport(l);}finally{transit.remove(p.getUniqueId());}}
    private boolean enterZone(Player p){
        UUID id=p.getUniqueId();if(active.contains(id))return true;
        try{if(vault.has(p))vault.restore(p);vault.enter(p);active.add(id);msg(p,"Welcome to MathWorld! Walk to a colored challenge.");return true;}
        catch(Exception ex){getLogger().warning("Cannot enter campus: "+ex);if(vault.has(p))p.kickPlayer("Inventory recovery required. Rejoin with MathWorld enabled.");else msg(p,"Close your inventory before entering.");return false;}
    }
    private boolean exitZone(Player p){
        UUID id=p.getUniqueId();departing.add(id);
        try{leavePlot(p);if(vault.has(p))vault.restore(p);active.remove(id);clearHud(p);menus.remove(id);return true;}
        catch(Exception e){getLogger().severe("Recovery required for "+id+": "+e);p.kickPlayer("MathWorld inventory recovery required. Rejoin with MathWorld enabled.");return false;}
        finally{departing.remove(id);}
    }
    private void recover(Player p){
        try{
            if(vault.has(p))vault.restore(p);
            if(!p.hasPlayedBefore()||hub(p.getLocation())||p.getWorld().getName().equals("mathworld_classroom"))teleport(p,lobby());
            if(hub(p.getLocation())){if(!enterZone(p))p.kickPlayer("Cannot safely enter MathWorld.");}
        }catch(Exception e){getLogger().severe("Recovery required: "+e);p.kickPlayer("MathWorld inventory recovery required.");}
    }
    @EventHandler public void join(PlayerJoinEvent e){recover(e.getPlayer());}
    @EventHandler public void quit(PlayerQuitEvent e){if(active.contains(e.getPlayer().getUniqueId()))exitZone(e.getPlayer());}
    @EventHandler public void respawn(PlayerRespawnEvent e){
        if(e.getPlayer().getWorld()==world)e.setRespawnLocation(lobby());
        getServer().getScheduler().runTask(this,()->{Player p=e.getPlayer();if(p.isOnline()&&hub(p.getLocation())&&!active.contains(p.getUniqueId()))enterZone(p);});
    }
    private void startPlot(Player p,Plot a){
        if(a.host!=null)return;
        a.host=p.getUniqueId();a.attempt=UUID.randomUUID();a.members.add(a.host);membership.put(a.host,a);a.activity=System.currentTimeMillis();a.finished=false;
        int w=3+random.nextInt(4),l=3+random.nextInt(4),h=2+random.nextInt(4);a.area=w*l;a.volume=a.area*h;
        int[][] fractions={{1,2},{1,3},{3,4},{3,8},{5,6},{7,12}};int[] f=fractions[random.nextInt(fractions.length)];a.numerator=f[0];a.denominator=f[1];a.woodRatio=2+random.nextInt(2);
        a.started=a.kind==Kind.GEOMETRY||a.kind==Kind.FRACTIONS;a.lastHit="";
        p.sendTitle("§a"+a.kind.name(),"§fRight-click the CONTROLS button",5,50,10);
        if(a.kind==Kind.FRACTIONS)p.getInventory().addItem(new ItemStack(Material.BLUE_WOOL,64));
        if(a.kind==Kind.GEOMETRY)p.getInventory().addItem(new ItemStack(Material.STONE,64));
    }
    private void ring(Player p,Plot a){
        if(!ready||!active.contains(p.getUniqueId())||membership.containsKey(p.getUniqueId()))return;
        if(a.host==null){if(teleport(p,a.inside()))startPlot(p,a);return;}
        if(a.finished||(a.kind==Kind.SURVIVAL&&a.started)||(a.kind==Kind.DARTS&&a.started)){msg(p,"This round is already underway.");return;}
        long now=System.currentTimeMillis();Request old=a.requests.get(p.getUniqueId());
        if(old!=null&&old.expires()>now){msg(p,"Request already pending.");return;}
        a.requests.put(p.getUniqueId(),new Request(p.getUniqueId(),now+1000L*getConfig().getInt("request-seconds",30)));
        Player host=Bukkit.getPlayer(a.host);if(host!=null)msg(host,p.getName()+" wants to join. Open CONTROLS to approve.");
        msg(p,"Doorbell sent.");
    }
    private void accept(Player host,String name,boolean yes){
        Plot a=membership.get(host.getUniqueId());Player p=Bukkit.getPlayerExact(name);
        if(a==null||!host.getUniqueId().equals(a.host)||p==null){msg(host,"No matching request.");return;}
        Request r=a.requests.remove(p.getUniqueId());
        if(r==null||r.expires()<System.currentTimeMillis()||membership.containsKey(p.getUniqueId())||!active.contains(p.getUniqueId())){msg(host,"Request expired.");return;}
        if(!yes){msg(p,"Host declined your request.");return;}
        int cap=a.kind==Kind.DARTS?2:Math.max(1,Math.min(4,getConfig().getInt("max-team-size",4)));
        if(a.members.size()>=cap||a.finished||((a.kind==Kind.DARTS||a.kind==Kind.SURVIVAL)&&a.started)){msg(host,"Plot full or round started.");return;}
        a.members.add(p.getUniqueId());membership.put(p.getUniqueId(),a);teleport(p,a.inside());
        if(!a.contains(p.getLocation())){a.members.remove(p.getUniqueId());membership.remove(p.getUniqueId());msg(host,"Teleport failed.");return;}
        team(a,p.getName()+" joined. "+a.members.size()+"/"+cap);
        if(a.kind==Kind.DARTS&&a.lobbyUntil>0&&a.members.size()==2)beginDarts(a,true);
    }
    private void leavePlot(Player p){
        Plot a=membership.get(p.getUniqueId());if(a==null)return;
        if(p.getUniqueId().equals(a.host)||a.kind==Kind.SURVIVAL&&a.started||a.kind==Kind.DARTS&&a.started){end(a,"Round ended: "+p.getName()+" left.");return;}
        a.members.remove(p.getUniqueId());membership.remove(p.getUniqueId());p.getInventory().clear();
        if(hub(p.getLocation())&&!departing.contains(p.getUniqueId()))teleport(p,a.outside());p.setFoodLevel(20);
    }
    private void end(Plot a,String reason){
        team(a,reason);for(UUID id:new ArrayList<>(a.members)){membership.remove(id);Player p=Bukkit.getPlayer(id);
            if(p!=null){p.closeInventory();p.getInventory().clear();p.setFoodLevel(20);if(hub(p.getLocation())&&!departing.contains(id))teleport(p,a.outside());}}
        for(Shot s:new ArrayList<>(shots.values()))if(s.plot()==a){s.arrow().remove();shots.remove(s.player());}
        // Restore changed blocks immediately; no full arena scan on every retry.
        for(var e:a.changes.entrySet())block(e.getKey()).setType(e.getValue(),false);
        a.changes.clear();a.built.clear();a.harvested.clear();a.members.clear();a.requests.clear();a.distance.clear();a.scores.clear();
        a.host=null;a.attempt=null;a.turn=null;a.started=false;a.finished=false;a.competitive=false;a.lobbyUntil=0;
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void move(PlayerMoveEvent e){
        Player p=e.getPlayer();UUID id=p.getUniqueId();if(transit.contains(id)||e.getTo()==null)return;
        Location to=e.getTo(),from=e.getFrom();
        if(!hub(to)){if(active.contains(id)&&!exitZone(p))e.setCancelled(true);return;}
        if(!active.contains(id)&&!enterZone(p)){e.setCancelled(true);return;}
        Plot old=membership.get(id),next=plot(to);
        if(old!=null&&next!=old){e.setCancelled(true);getServer().getScheduler().runTask(this,()->{if(membership.get(id)==old)leavePlot(p);});return;}
        if(next!=null&&old!=next){
            if(!ready||next.host!=null||!next.entrance(to)){e.setCancelled(true);if(from.getBlockZ()!=to.getBlockZ()||from.getBlockX()!=to.getBlockX())msg(p,"Use the marked entrance or ring the doorbell.");return;}
            startPlot(p,next);
        }
        Plot a=membership.get(id);
        if(a!=null&&a.kind==Kind.SURVIVAL&&a.started){
            double step=Math.hypot(to.getX()-from.getX(),to.getZ()-from.getZ());
            if(step>0){double d=a.distance.merge(id,step,Double::sum);p.setFoodLevel(Math.max(0,20-Rules.hungerCost(d)));a.activity=System.currentTimeMillis();
                if(Rules.hungerCost(d)>=20){e.setCancelled(true);Bukkit.getScheduler().runTask(this,()->{if(membership.get(id)==a)end(a,"Out of hunger. Plan a shorter route!");});}}
        }
        if(a!=null&&a.kind==Kind.DARTS&&a.started&&to.getZ()<a.z+8){e.setCancelled(true);}
        if(a!=null&&from.distanceSquared(to)>.001)a.activity=System.currentTimeMillis();
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void tp(PlayerTeleportEvent e){
        Player p=e.getPlayer();UUID id=p.getUniqueId();
        if(transit.contains(id))return;
        if(hub(e.getTo())){
            Plot a=plot(e.getTo());if(a!=null&&membership.get(id)!=a){e.setCancelled(true);return;}
            if(!active.contains(id)&&!enterZone(p)){e.setCancelled(true);return;}
            if(membership.containsKey(id)&&membership.get(id)!=a){departing.add(id);try{leavePlot(p);}finally{departing.remove(id);}}
        }else if(active.contains(id)&&!exitZone(p))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void place(BlockPlaceEvent e){
        if(!hub(e.getBlock().getLocation())){if(active.contains(e.getPlayer().getUniqueId()))e.setCancelled(true);return;}
        Plot a=membership.get(e.getPlayer().getUniqueId());Block b=e.getBlock();
        Material m=b.getType();boolean allowed=SUPPLIES.contains(m);
        if(a!=null&&a.kind==Kind.SURVIVAL)allowed=List.of(Material.OAK_PLANKS,Material.OAK_LOG,Material.COBBLESTONE,Material.CRAFTING_TABLE,Material.FURNACE,Material.OAK_DOOR).contains(m);
        // Doors are two-block structures with separate restoration bookkeeping.
        if(a==null||a.finished||!a.started||!a.contains(e.getPlayer().getLocation())||!a.editable(b)||!allowed||e instanceof BlockMultiPlaceEvent&&m!=Material.OAK_DOOR){e.setCancelled(true);return;}
        if(e instanceof BlockMultiPlaceEvent multi){
            for(var state:multi.getReplacedBlockStates())if(!a.editable(state.getBlock())){e.setCancelled(true);return;}
            for(var state:multi.getReplacedBlockStates()){a.changes.putIfAbsent(cell(state.getBlock()),state.getType());a.built.add(cell(state.getBlock()));}
        }else{a.changes.putIfAbsent(cell(b),e.getBlockReplacedState().getType());a.built.add(cell(b));}
        a.activity=System.currentTimeMillis();
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void breakBlock(BlockBreakEvent e){
        if(hub(e.getBlock().getLocation()))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void interact(PlayerInteractEvent e){
        Player p=e.getPlayer();if(e.getAction()!=Action.RIGHT_CLICK_BLOCK)return;
        Block b=e.getClickedBlock();if(b==null||!hub(b.getLocation()))return;
        if(e.getHand()!=EquipmentSlot.HAND){e.setCancelled(true);return;}
        if(perimeter(b.getX(),b.getZ())&&b.getType()==Material.OAK_FENCE_GATE){e.setCancelled(true);gate(b);return;}
        if(!active.contains(p.getUniqueId())){e.setCancelled(true);return;}
        for(Plot a:plots)if(b.getX()==a.x+2&&b.getY()==Y+2&&b.getZ()==a.z+17){e.setCancelled(true);ring(p,a);return;}
        if(b.getX()==cx+12&&b.getY()==Y+2&&b.getZ()==cz+5){e.setCancelled(true);supplies(p);return;}
        Plot a=membership.get(p.getUniqueId());
        if(a!=null&&b.getX()==a.x+8&&b.getY()==Y+2&&b.getZ()==a.z+11){e.setCancelled(true);controls(p,a);return;}
        if(a!=null&&a.kind==Kind.SURVIVAL&&a.started&&a.editable(b)){
            if(b.getType()==Material.CRAFTING_TABLE||b.getType()==Material.OAK_DOOR)return;
            if(!a.built.contains(cell(b))&&(b.getType()==Material.OAK_LOG||b.getType()==Material.COBBLESTONE)){
                e.setCancelled(true);
                Material tool=p.getInventory().getItemInMainHand().getType();
                if(b.getType()==Material.OAK_LOG&&!tool.name().endsWith("_AXE")||b.getType()==Material.COBBLESTONE&&!tool.name().endsWith("_PICKAXE")){msg(p,"Use your axe on logs or pickaxe on stone (right-click).");return;}
                if(a.harvested.contains(cell(b))){msg(p,"Resource already collected.");return;}
                if(p.getInventory().addItem(new ItemStack(b.getType())).isEmpty()){a.harvested.add(cell(b));a.activity=System.currentTimeMillis();msg(p,"Collected "+b.getType().name().toLowerCase(Locale.ROOT).replace('_',' '));}
                else msg(p,"Inventory full.");
                return;
            }
        }
        // Disallow item-driven edits (stripping logs, tilling, lighting fires, etc.).
        Material held=p.getInventory().getItemInMainHand().getType();
        boolean building=a!=null&&a.started&&!a.finished&&(SUPPLIES.contains(held)||a.kind==Kind.SURVIVAL&&List.of(Material.CRAFTING_TABLE,Material.FURNACE,Material.OAK_DOOR).contains(held));
        boolean bow=a!=null&&a.kind==Kind.DARTS&&a.started&&held==Material.BOW;
        if(!building&&!bow){e.setCancelled(true);return;}
        if(b.getType().isInteractable())e.setUseInteractedBlock(Event.Result.DENY);
    }
    private void menuItem(Inventory inv,Map<Integer,Runnable> actions,int slot,Material icon,String name,String description,Runnable action){
        ItemStack stack=new ItemStack(icon);var meta=stack.getItemMeta();meta.setDisplayName(name);meta.setLore(List.of(description));stack.setItemMeta(meta);inv.setItem(slot,stack);actions.put(slot,action);
    }
    private void controls(Player p,Plot a){
        if(membership.get(p.getUniqueId())!=a)return;
        Inventory inv=Bukkit.createInventory(null,54,CONTROLS);Map<Integer,Runnable> actions=new HashMap<>();
        boolean host=p.getUniqueId().equals(a.host);
        menuItem(inv,actions,0,Material.BOOK,"§bChallenge rules",a.task(),()->{p.sendTitle("§b"+a.kind.name(),"§f"+a.task(),5,70,10);controls(p,a);});
        menuItem(inv,actions,8,Material.REDSTONE,"§cLeave challenge","Return to the campus; a host leaving resets the round.",()->leavePlot(p));
        if(a.kind==Kind.GEOMETRY||a.kind==Kind.FRACTIONS)menuItem(inv,actions,2,Material.CHEST,"§eBuilding supplies","Choose temporary classroom blocks.",()->supplies(p));
        if(host&&a.started&&a.kind!=Kind.DARTS){
            menuItem(inv,actions,4,Material.EMERALD,"§aSubmit solution","Check the current construction against the objective.",()->submit(p,a));
            menuItem(inv,actions,6,Material.ARROW,"§eUndo last placement","Remove one placed block through the menu; refund it.",()->undo(p,a));
        }
        if(host&&!a.started&&a.kind==Kind.SURVIVAL)menuItem(inv,actions,4,Material.EMERALD,"§aStart survival","Right-click local resources with tools; travel costs hunger.",()->survival(a));
        if(host&&!a.started&&a.kind==Kind.DARTS){
            menuItem(inv,actions,3,Material.BOW,"§aSolo practice","Reach exactly zero with three shots per turn.",()->beginDarts(a,false));
            menuItem(inv,actions,5,Material.ARROW,"§6Two-player match","Open a timed lobby or start with an accepted guest.",()->compete(p,a));
        }
        if(host){
            int slot=9;
            for(Request req:new ArrayList<>(a.requests.values())){
                if(slot>43)break;Player guest=Bukkit.getPlayer(req.player());if(guest==null||req.expires()<System.currentTimeMillis())continue;
                String name=guest.getName();menuItem(inv,actions,slot++,Material.LIME_WOOL,"§aAccept "+name,"Let this player join.",()->accept(p,name,true));
                menuItem(inv,actions,slot++,Material.RED_WOOL,"§cDecline "+name,"Reject this request.",()->accept(p,name,false));
            }
            menuItem(inv,actions,49,Material.PAPER,"§bRefresh requests","View new doorbell requests.",()->controls(p,a));
        }
        p.closeInventory();menus.put(p.getUniqueId(),actions);p.openInventory(inv);
    }
    private void compete(Player p,Plot a){
        if(a.started||!p.getUniqueId().equals(a.host))return;
        if(a.members.size()==2){beginDarts(a,true);return;}
        a.lobbyUntil=System.currentTimeMillis()+1000L*Math.max(15,getConfig().getInt("dart-lobby-seconds",45));
        for(UUID u:active){Player q=Bukkit.getPlayer(u);if(q!=null)msg(q,p.getName()+" opened Darts plot "+a.id+". Ring its doorbell!");}
    }
    private void undo(Player p,Plot a){
        if(membership.get(p.getUniqueId())!=a||!p.getUniqueId().equals(a.host)||!a.started||a.finished||a.built.isEmpty())return;
        Rules.Cell last=null;for(Rules.Cell c:a.built)last=c;
        Block b=block(last);Material m=b.getType();List<Rules.Cell> remove=new ArrayList<>();remove.add(last);
        if(b.getBlockData() instanceof Door door){
            Rules.Cell other=cell(b.getRelative(door.getHalf()==org.bukkit.block.data.Bisected.Half.TOP?BlockFace.DOWN:BlockFace.UP));
            if(a.built.contains(other))remove.add(other);
        }
        if(!m.isAir()&&!p.getInventory().addItem(new ItemStack(m)).isEmpty()){msg(p,"Inventory full; make room before undo.");return;}
        for(Rules.Cell c:remove){Material original=a.changes.remove(c);if(original!=null)block(c).setType(original,false);a.built.remove(c);}
        a.activity=System.currentTimeMillis();msg(p,"Last placement undone.");
    }
    private void supplies(Player p){
        Plot a=membership.get(p.getUniqueId());if(!active.contains(p.getUniqueId())||a!=null&&(a.kind==Kind.SURVIVAL||a.kind==Kind.DARTS)){msg(p,"Supplies are only available in the hub and building plots.");return;}
        Inventory inv=Bukkit.createInventory(null,36,SUPPLY_MENU);for(Material m:SUPPLIES)inv.addItem(new ItemStack(m,64));p.openInventory(inv);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void inventoryOpen(InventoryOpenEvent e){
        if(!(e.getPlayer() instanceof Player p)||!active.contains(p.getUniqueId()))return;
        if(e.getView().getTitle().equals(SUPPLY_MENU)||e.getView().getTitle().equals(CONTROLS))return;
        var t=e.getInventory().getType();Plot a=membership.get(p.getUniqueId());
        if(t!=InventoryType.CRAFTING&&t!=InventoryType.PLAYER&&!(t==InventoryType.WORKBENCH&&a!=null&&a.kind==Kind.SURVIVAL&&a.started))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void click(InventoryClickEvent e){
        if(!(e.getWhoClicked() instanceof Player p)||!active.contains(p.getUniqueId()))return;
        if(e.getView().getTitle().equals(CONTROLS)){
            e.setCancelled(true);Map<Integer,Runnable> actions=menus.get(p.getUniqueId());
            if(actions!=null&&e.getRawSlot()>=0&&e.getRawSlot()<e.getView().getTopInventory().getSize()){
                Runnable action=actions.get(e.getRawSlot());if(action!=null){menus.remove(p.getUniqueId());Plot selected=membership.get(p.getUniqueId());getServer().getScheduler().runTask(this,()->{if(p.isOnline()&&selected!=null&&membership.get(p.getUniqueId())==selected){p.closeInventory();action.run();}});}
            }return;
        }
        if(e.getView().getTitle().equals(SUPPLY_MENU)){e.setCancelled(true);if(e.getRawSlot()>=0&&e.getRawSlot()<e.getView().getTopInventory().getSize()&&e.getCurrentItem()!=null&&SUPPLIES.contains(e.getCurrentItem().getType()))p.getInventory().addItem(e.getCurrentItem().clone());}
        else if(e.getClick()==ClickType.DROP||e.getClick()==ClickType.CONTROL_DROP||e.getClick()==ClickType.CREATIVE)e.setCancelled(true);
    }
    @EventHandler public void drag(InventoryDragEvent e){if(e.getView().getTitle().equals(SUPPLY_MENU)||e.getView().getTitle().equals(CONTROLS))e.setCancelled(true);}
    @EventHandler public void closeMenu(InventoryCloseEvent e){if(e.getView().getTitle().equals(CONTROLS))menus.remove(e.getPlayer().getUniqueId());}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void craft(CraftItemEvent e){
        if(!(e.getWhoClicked() instanceof Player p)||!active.contains(p.getUniqueId()))return;
        Plot a=membership.get(p.getUniqueId());ItemStack result=e.getRecipe().getResult();
        if(a==null||a.kind!=Kind.SURVIVAL||!a.started||!List.of(Material.OAK_PLANKS,Material.STICK,Material.CRAFTING_TABLE,Material.FURNACE,Material.OAK_DOOR,Material.WOODEN_AXE,Material.WOODEN_PICKAXE,Material.STONE_AXE,Material.STONE_PICKAXE).contains(result.getType()))e.setCancelled(true);
    }
    @EventHandler public void itemSpawn(ItemSpawnEvent e){if(hub(e.getLocation()))e.setCancelled(true);}
    @EventHandler public void nonPlayerInteraction(PlayerInteractEntityEvent e){if(hub(e.getPlayer().getLocation()))e.setCancelled(true);}
    @EventHandler public void bucket(PlayerBucketEmptyEvent e){if(hub(e.getPlayer().getLocation())||hub(e.getBlock().getLocation()))e.setCancelled(true);}
    @EventHandler public void bucketFill(PlayerBucketFillEvent e){if(hub(e.getPlayer().getLocation())||hub(e.getBlock().getLocation()))e.setCancelled(true);}
    @EventHandler public void drop(PlayerDropItemEvent e){if(active.contains(e.getPlayer().getUniqueId()))e.setCancelled(true);}
    @EventHandler public void pickup(EntityPickupItemEvent e){if(hub(e.getEntity().getLocation()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void spawn(CreatureSpawnEvent e){if(hub(e.getLocation()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void mobMove(io.papermc.paper.event.entity.EntityMoveEvent e){if(e.getEntity() instanceof Mob&&hub(e.getTo()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void mobTeleport(EntityTeleportEvent e){if(e.getEntity() instanceof Mob&&hub(e.getTo()))e.setCancelled(true);}
    @EventHandler public void damage(EntityDamageEvent e){if(hub(e.getEntity().getLocation()))e.setCancelled(true);}
    @EventHandler public void food(FoodLevelChangeEvent e){if(hub(e.getEntity().getLocation()))e.setCancelled(true);}
    @EventHandler public void eat(PlayerItemConsumeEvent e){if(active.contains(e.getPlayer().getUniqueId()))e.setCancelled(true);}
    @EventHandler public void vehicle(VehicleEnterEvent e){if(hub(e.getVehicle().getLocation()))e.setCancelled(true);}
    @EventHandler public void flight(PlayerToggleFlightEvent e){if(active.contains(e.getPlayer().getUniqueId()))e.setCancelled(true);}
    @EventHandler public void explode(EntityExplodeEvent e){if(hub(e.getLocation()))e.setCancelled(true);else e.blockList().removeIf(b->hub(b.getLocation()));}
    @EventHandler public void explodeBlock(BlockExplodeEvent e){if(hub(e.getBlock().getLocation()))e.setCancelled(true);else e.blockList().removeIf(b->hub(b.getLocation()));}
    @EventHandler public void flow(BlockFromToEvent e){if(hub(e.getBlock().getLocation())||hub(e.getToBlock().getLocation()))e.setCancelled(true);}
    @EventHandler public void ignite(BlockIgniteEvent e){if(hub(e.getBlock().getLocation()))e.setCancelled(true);}
    @EventHandler public void burn(BlockBurnEvent e){if(hub(e.getBlock().getLocation()))e.setCancelled(true);}
    @EventHandler public void piston(BlockPistonExtendEvent e){if(hub(e.getBlock().getLocation())||e.getBlocks().stream().anyMatch(b->hub(b.getLocation())||hub(b.getRelative(e.getDirection()).getLocation())))e.setCancelled(true);}
    @EventHandler public void retract(BlockPistonRetractEvent e){if(hub(e.getBlock().getLocation())||e.getBlocks().stream().anyMatch(b->hub(b.getLocation())||hub(b.getRelative(e.getDirection().getOppositeFace()).getLocation())))e.setCancelled(true);}
    @EventHandler public void falling(EntityChangeBlockEvent e){if(hub(e.getBlock().getLocation()))e.setCancelled(true);}
    @EventHandler public void fade(BlockFadeEvent e){if(hub(e.getBlock().getLocation()))e.setCancelled(true);}
    @EventHandler public void spread(BlockSpreadEvent e){if(hub(e.getBlock().getLocation()))e.setCancelled(true);}
    @EventHandler public void grow(BlockGrowEvent e){if(hub(e.getBlock().getLocation()))e.setCancelled(true);}
    @EventHandler public void dispense(BlockDispenseEvent e){if(hub(e.getBlock().getLocation()))e.setCancelled(true);}
    private boolean commandBypass(Player p){return getConfig().getBoolean("allow-operator-commands-outside",false)&&p.isOp()&&!hub(p.getLocation());}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void command(PlayerCommandPreprocessEvent e){
        if(e.getMessage().trim().equalsIgnoreCase("/math spawn"))return;
        if(!commandBypass(e.getPlayer())){e.setCancelled(true);msg(e.getPlayer(),"Only /math spawn is available.");}
    }
    @EventHandler public void visibleCommands(PlayerCommandSendEvent e){
        if(!commandBypass(e.getPlayer()))e.getCommands().removeIf(c->!c.equalsIgnoreCase("math"));
    }
    private int points(UUID id){return ledger.getInt("players."+id);}
    private void award(Plot a,Collection<UUID> winners,int amount){
        if(a.finished)return;
        String key="attempts."+a.attempt;if(ledger.contains(key)){a.finished=true;return;}
        Map<UUID,Integer> before=new HashMap<>();
        for(UUID id:winners){before.put(id,points(id));ledger.set("players."+id,points(id)+amount);}
        ledger.set(key,true);
        try{InventoryVault.write(ledger,pointsFile);a.finished=true;for(UUID id:a.members){Player p=Bukkit.getPlayer(id);if(p!=null)p.sendTitle("§aCHALLENGE COMPLETE",winners.contains(id)?"§e+"+amount+" achievement points":"§fRound complete",5,65,15);}}
        catch(IOException ex){ledger.set(key,null);before.forEach((id,n)->ledger.set("players."+id,n));team(a,"Could not save reward; try submitting again.");getLogger().warning(ex.toString());}
    }
    private void submit(Player p,Plot a){
        if(a==null||!a.started||a.finished||a.kind==Kind.DARTS||!p.getUniqueId().equals(a.host)){msg(p,"Only the active challenge host can submit.");return;}
        boolean valid=false;
        if(a.kind==Kind.FRACTIONS){int n=0;for(int x=-4;x<=3;x++)for(int z=-3;z<=2;z++)if(world.getBlockAt(a.x+x,Y+1,a.z+z).getType()==Material.BLUE_WOOL)n++;
            valid=Rules.fraction(n,48,a.numerator,a.denominator);msg(p,"Blue cells: "+n+"/48; target "+a.numerator+"/"+a.denominator+".");}
        if(a.kind==Kind.GEOMETRY){
            Set<Rules.Cell> cells=new HashSet<>(a.built);cells.removeIf(c->!SUPPLIES.contains(block(c).getType()));
            if(!cells.isEmpty()){
                int minX=cells.stream().mapToInt(Rules.Cell::x).min().orElseThrow(),maxX=cells.stream().mapToInt(Rules.Cell::x).max().orElseThrow();
                int minZ=cells.stream().mapToInt(Rules.Cell::z).min().orElseThrow(),maxZ=cells.stream().mapToInt(Rules.Cell::z).max().orElseThrow();
                int minY=cells.stream().mapToInt(Rules.Cell::y).min().orElseThrow(),maxY=cells.stream().mapToInt(Rules.Cell::y).max().orElseThrow();
                int base=(maxX-minX+1)*(maxZ-minZ+1),v=base*(maxY-minY+1);
                valid=minY==Y+1&&base==a.area&&v==a.volume&&v==cells.size()&&Rules.connected(cells);
                msg(p,"Bounding base "+base+"; actual blocks "+cells.size()+"; bounding volume "+v+". Solid prism required.");
            }
        }
        if(a.kind==Kind.SURVIVAL){valid=shelter(a);msg(p,valid?"Shelter meets requirements.":"Need a complete rectangular shell, closed door, wood ratio, interior crafting table and furnace, and hunger remaining.");}
        if(valid){award(a,a.members,a.kind==Kind.SURVIVAL?30:a.kind==Kind.GEOMETRY?15:10);if(a.finished)end(a,"Challenge complete!");}
        else msg(p,"Not yet — revise and submit again.");
    }
    private boolean wood(Material m){return m==Material.OAK_LOG||m==Material.OAK_PLANKS||m==Material.OAK_DOOR;}
    private boolean shelter(Plot a){
        Set<Rules.Cell> shell=new HashSet<>(a.built);shell.removeIf(c->{Material m=block(c).getType();return m.isAir()||m==Material.CRAFTING_TABLE||m==Material.FURNACE;});
        if(shell.isEmpty()||!Rules.connected(shell))return false;
        int x0=shell.stream().mapToInt(Rules.Cell::x).min().orElseThrow(),x1=shell.stream().mapToInt(Rules.Cell::x).max().orElseThrow();
        int z0=shell.stream().mapToInt(Rules.Cell::z).min().orElseThrow(),z1=shell.stream().mapToInt(Rules.Cell::z).max().orElseThrow();
        int y0=shell.stream().mapToInt(Rules.Cell::y).min().orElseThrow(),y1=shell.stream().mapToInt(Rules.Cell::y).max().orElseThrow();
        if(x1-x0<2||z1-z0<2||y1-y0<3||y0!=Y+1)return false;
        int n=0,w=0,doors=0;boolean table=false,furnace=false,walkable=false;
        for(int x=x0;x<=x1;x++)for(int y=y0;y<=y1;y++)for(int z=z0;z<=z1;z++){
            Rules.Cell c=new Rules.Cell(x,y,z);Block b=block(c);Material m=b.getType();
            boolean side=x==x0||x==x1||z==z0||z==z1;
            if(side||y==y0||y==y1){
                if(!shell.contains(c))return false;
                if(b.getBlockData() instanceof Door door){if(!side||y==y0||y==y1||door.isOpen())return false;if(door.getHalf()==org.bukkit.block.data.Bisected.Half.BOTTOM){if(y!=y0+1)return false;doors++;}}
                else if(!m.isSolid())return false;
                n++;if(wood(m))w++;
            }else{
                if(shell.contains(c))return false;
                if(a.built.contains(c)&&m==Material.CRAFTING_TABLE)table=true;
                if(a.built.contains(c)&&m==Material.FURNACE)furnace=true;
                if(y==y0+1&&m.isAir()&&block(new Rules.Cell(x,y+1,z)).getType().isAir())walkable=true;
            }
        }
        return doors==1&&table&&furnace&&walkable&&4*w>=a.woodRatio*n&&a.members.stream().allMatch(id->Rules.hungerCost(a.distance.getOrDefault(id,0d))<20);
    }
    private void survival(Plot a){
        a.started=true;a.requests.clear();
        for(UUID id:a.members){Player p=Bukkit.getPlayer(id);if(p==null)continue;p.closeInventory();p.getInventory().clear();p.getInventory().addItem(new ItemStack(Material.WOODEN_AXE),new ItemStack(Material.WOODEN_PICKAXE));p.setFoodLevel(20);p.setSaturation(0);a.distance.put(id,0d);teleport(p,new Location(world,a.x+.5,Y+1,a.z+10.5));}
        team(a,"START! Use local resources only. "+a.task());
    }
    private void beginDarts(Plot a,boolean competitive){
        if(a.started||a.host==null)return;
        if(competitive&&a.members.size()!=2){a.lobbyUntil=0;team(a,"No opponent joined. Open CONTROLS to retry or play solo.");return;}
        if(!competitive&&a.members.size()!=1){team(a,"Practice is solo; select two-player match with your guest.");return;}
        a.started=true;a.competitive=competitive;a.lobbyUntil=0;a.requests.clear();a.scores.clear();
        int target=Math.max(1,getConfig().getInt("dart-target",61));
        for(UUID id:a.members){a.scores.put(id,target);Player p=Bukkit.getPlayer(id);if(p!=null){p.closeInventory();p.getInventory().clear();p.getInventory().addItem(new ItemStack(Material.BOW));teleport(p,new Location(world,a.x+.5,Y+1,a.z+9.5,180,0));}}
        a.turn=a.host;nextTurn(a,false);
    }
    private void nextTurn(Plot a,boolean advance){
        if(advance&&a.competitive)a.turn=a.members.stream().filter(id->!id.equals(a.turn)).findFirst().orElse(a.host);
        a.throwsLeft=3;a.turnStart=a.scores.get(a.turn);a.deadline=System.currentTimeMillis()+1000L*Math.max(10,getConfig().getInt("dart-turn-seconds",30));
        for(UUID id:a.members){Player p=Bukkit.getPlayer(id);if(p!=null){p.getInventory().remove(Material.ARROW);if(id.equals(a.turn))p.getInventory().addItem(new ItemStack(Material.ARROW,3));}}
        Player p=Bukkit.getPlayer(a.turn);team(a,(p==null?"Player":p.getName())+"'s turn. Remaining: "+a.turnStart+". 3 darts.");
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void shoot(EntityShootBowEvent e){
        if(!(e.getEntity() instanceof Player p)||!hub(p.getLocation()))return;
        Plot a=membership.get(p.getUniqueId());if(a==null||a.kind!=Kind.DARTS||!a.started||a.finished||!p.getUniqueId().equals(a.turn)||shots.containsKey(a.turn)||p.getLocation().getZ()<a.z+8||!(e.getProjectile() instanceof Arrow arrow)){e.setCancelled(true);return;}
        arrow.setPickupStatus(AbstractArrow.PickupStatus.DISALLOWED);shots.put(a.turn,new Shot(a,a.turn,System.currentTimeMillis(),arrow));a.activity=System.currentTimeMillis();
    }
    @EventHandler public void hit(ProjectileHitEvent e){
        if(!(e.getEntity() instanceof Arrow arrow)||!(arrow.getShooter() instanceof Player p))return;
        Shot s=shots.get(p.getUniqueId());if(s==null||!s.arrow().getUniqueId().equals(arrow.getUniqueId()))return;
        Plot a=s.plot();Block b=e.getHitBlock();Rules.Hit hit=new Rules.Hit(0,0);
        if(b!=null&&b.getZ()==a.z-12)hit=Rules.hit(b.getX()-a.x,b.getY()-(Y+9));
        resolve(s,hit);
    }
    private void resolve(Shot s,Rules.Hit hit){
        shots.remove(s.player());s.arrow().remove();Plot a=s.plot();
        if(!a.started||a.finished||!s.player().equals(a.turn))return;
        int rem=a.scores.get(a.turn),points=hit.points();int after=Rules.scoreAfter(rem,a.turnStart,points);a.scores.put(a.turn,after);
        a.lastHit=points>rem?"Bust! Score restored to "+after:points==0?"Miss: 0 points":hit.number()+" x "+hit.multiplier()+" = "+points+" | "+rem+" - "+points+" = "+after;
        team(a,a.lastHit);
        if(points>rem){team(a,"Bust! Turn score restored.");nextTurn(a,true);return;}
        if(after==0){award(a,List.of(a.turn),a.competitive?15:5);if(a.finished)end(a,"Exact target reached!");else nextTurn(a,false);return;}
        if(--a.throwsLeft<=0)nextTurn(a,true);
    }
    private static double match(int actual,int target){
        return Rules.match(actual,target);
    }
    private Hud buildingHud(Plot a){
        if(a.kind==Kind.FRACTIONS){
            int n=0;for(int x=-4;x<=3;x++)for(int z=-3;z<=2;z++)if(world.getBlockAt(a.x+x,Y+1,a.z+z).getType()==Material.BLUE_WOOL)n++;
            int target=48*a.numerator/a.denominator;String delta=n==target?"Exact! Submit":n<target?"Add "+(target-n)+" blue blocks":"Undo "+(n-target)+" blue blocks";
            return new Hud("FRACTIONS | Fill "+a.numerator+"/"+a.denominator+" of the 48 cells","Blue cells: "+n+"/"+target+" | "+n+"/48",delta+" | CONTROLS to submit / undo",match(n,target));
        }
        if(a.built.isEmpty())return new Hud("GEOMETRY | Base "+a.area+" | Volume "+a.volume,"Base 0/"+a.area+" | Blocks 0/"+a.volume,"Build a solid prism on the floor; CONTROLS to submit",0);
        Set<Rules.Cell> cells=new HashSet<>(a.built);cells.removeIf(c->!SUPPLIES.contains(block(c).getType()));
        if(cells.isEmpty())return new Hud(a.task(),"No placed blocks","Build on the marked floor",0);
        int x0=cells.stream().mapToInt(Rules.Cell::x).min().orElseThrow(),x1=cells.stream().mapToInt(Rules.Cell::x).max().orElseThrow();
        int z0=cells.stream().mapToInt(Rules.Cell::z).min().orElseThrow(),z1=cells.stream().mapToInt(Rules.Cell::z).max().orElseThrow();
        int y0=cells.stream().mapToInt(Rules.Cell::y).min().orElseThrow(),y1=cells.stream().mapToInt(Rules.Cell::y).max().orElseThrow();
        int base=(x1-x0+1)*(z1-z0+1),volume=base*(y1-y0+1),missing=volume-cells.size();
        boolean valid=y0==Y+1&&base==a.area&&volume==a.volume&&missing==0&&Rules.connected(cells);
        String detail=valid?"Exact solid prism! CONTROLS to submit":y0!=Y+1?"Build from the floor":missing>0?"Fill "+missing+" gaps in bounding prism":"Adjust base or height to match targets";
        return new Hud("GEOMETRY | Base "+a.area+" | Volume "+a.volume,"Base "+base+"/"+a.area+" | Blocks "+cells.size()+"/"+a.volume,detail,Math.min(match(base,a.area),Math.min(match(cells.size(),a.volume),(double)cells.size()/volume)));
    }
    private Hud shelterHud(Plot a){
        if(!a.started)return new Hud("SURVIVAL | Build a shelter with "+a.woodRatio+"/4 wood","Host: invite team, then select START in CONTROLS","40 blocks travel per player; right-click resources with tools",0);
        Set<Rules.Cell> shell=new HashSet<>(a.built);shell.removeIf(c->{Material m=block(c).getType();return m.isAir()||m==Material.CRAFTING_TABLE||m==Material.FURNACE;});
        if(shell.isEmpty())return new Hud("SURVIVAL | Wood >= "+a.woodRatio+"/4 of shell","Shell 0 blocks | Wood 0%","Click logs / stone with tools; build floor, walls, roof",0);
        int x0=shell.stream().mapToInt(Rules.Cell::x).min().orElseThrow(),x1=shell.stream().mapToInt(Rules.Cell::x).max().orElseThrow();
        int z0=shell.stream().mapToInt(Rules.Cell::z).min().orElseThrow(),z1=shell.stream().mapToInt(Rules.Cell::z).max().orElseThrow();
        int y0=shell.stream().mapToInt(Rules.Cell::y).min().orElseThrow(),y1=shell.stream().mapToInt(Rules.Cell::y).max().orElseThrow();
        int width=Math.max(3,x1-x0+1),length=Math.max(3,z1-z0+1),height=Math.max(4,y1-y0+1);
        int need=width*length*height-(width-2)*(length-2)*(height-2),placed=0,w=0,doors=0;
        boolean table=false,furnace=false;
        for(Rules.Cell c:a.built){
            Block b=block(c);Material m=b.getType();
            boolean edge=c.x()==x0||c.x()==x0+width-1||c.z()==z0||c.z()==z0+length-1||c.y()==y0||c.y()==y0+height-1;
            if(edge&&shell.contains(c)){placed++;if(wood(m))w++;if(b.getBlockData() instanceof Door d&&!d.isOpen()&&d.getHalf()==org.bukkit.block.data.Bisected.Half.BOTTOM)doors++;}
            if(!edge&&m==Material.CRAFTING_TABLE)table=true;if(!edge&&m==Material.FURNACE)furnace=true;
        }
        int percent=placed==0?0:100*w/placed;
        boolean valid=shelter(a);
        String detail=valid?"Shelter valid! CONTROLS to submit":doors==1&&table&&furnace?"Check sealed floor/roof, closed door and standing space":"Door "+(doors==1?"OK":"NO")+" | Table "+(table?"OK":"NO")+" | Furnace "+(furnace?"OK":"NO");
        double completion=valid?1:Math.min(.95,Math.min((double)placed/need,Math.min(1,(double)percent/(25*a.woodRatio))));
        return new Hud("SURVIVAL | Wood >= "+(25*a.woodRatio)+"% of shell","Shell "+placed+"/"+need+" | Wood "+percent+"%/"+(25*a.woodRatio)+"%",detail,completion);
    }
    private Hud dartHud(Plot a,UUID id,long now){
        int target=Math.max(1,getConfig().getInt("dart-target",61));
        if(!a.started)return new Hud("DARTS | Reach exactly zero from "+target,"Host: select solo or two-player in CONTROLS",a.lobbyUntil>now?"Lobby open: "+((a.lobbyUntil-now+999)/1000)+"s | Ring doorbell":"Three shots per turn | 1x inner, 2x outer",0);
        int rem=a.scores.getOrDefault(id,target);
        String opponent=a.competitive?" | Opponent "+a.scores.entrySet().stream().filter(e->!e.getKey().equals(id)).map(Map.Entry::getValue).findFirst().orElse(target):"";
        return new Hud("DARTS | Reach 0 exactly; overshoot resets turn","Remaining "+rem+"/"+target+opponent+" | "+(id.equals(a.turn)?"YOUR TURN":"Wait")+" | "+a.throwsLeft+" shots", (a.lastHit.isEmpty()?"Behind yellow line; aim at 1x / 2x":a.lastHit)+" | "+Math.max(0,(a.deadline-now+999)/1000)+"s",1-(double)rem/target);
    }
    private void clearHud(Player p){List<BossBar> bars=huds.remove(p.getUniqueId());if(bars!=null)bars.forEach(BossBar::removeAll);}
    private void showHud(Player p,Hud h){
        List<BossBar> bars=huds.computeIfAbsent(p.getUniqueId(),id->{
            List<BossBar> out=List.of(Bukkit.createBossBar("",BarColor.BLUE,BarStyle.SOLID),Bukkit.createBossBar("",BarColor.GREEN,BarStyle.SEGMENTED_10),Bukkit.createBossBar("",BarColor.YELLOW,BarStyle.SOLID));
            out.forEach(b->b.addPlayer(p));return out;
        });
        String[] lines={h.objective(),h.progress(),h.detail()};
        for(int i=0;i<3;i++){
            BossBar b=bars.get(i);if(!b.getTitle().equals(lines[i]))b.setTitle(lines[i]);
            double v=i==1?Math.max(0,Math.min(1,h.fraction())):1;if(b.getProgress()!=v)b.setProgress(v);
        }
    }
    private void tick(){
        // Fallback for entities loaded from disk or moved by other plugins.
        for(LivingEntity entity:world.getLivingEntities())if(entity instanceof Mob&&hub(entity.getLocation()))entity.remove();
        long now=System.currentTimeMillis();
        for(Shot shot:new ArrayList<>(shots.values()))if(now-shot.launched()>5000||!shot.arrow().isValid()||!shot.plot().contains(shot.arrow().getLocation()))resolve(shot,new Rules.Hit(0,0));
        for(Plot a:plots){if(a.host==null)continue;a.requests.values().removeIf(r->r.expires()<now);
            if(now-a.activity>1000L*Math.max(60,getConfig().getInt("idle-seconds",300))){end(a,"Idle timeout.");continue;}
            if(a.kind==Kind.DARTS&&a.lobbyUntil>0&&now>=a.lobbyUntil)beginDarts(a,true);
            if(a.kind==Kind.DARTS&&a.started&&!a.finished&&now>=a.deadline){Shot shot=shots.remove(a.turn);if(shot!=null)shot.arrow().remove();team(a,"Turn timed out.");nextTurn(a,true);}
            Hud shared=switch(a.kind){case GEOMETRY,FRACTIONS->buildingHud(a);case SURVIVAL->shelterHud(a);case DARTS->null;};
            for(UUID id:a.members){Player p=Bukkit.getPlayer(id);if(p==null)continue;
                Hud h=a.kind==Kind.DARTS?dartHud(a,id,now):shared;
                if(a.kind==Kind.SURVIVAL&&a.started)h=new Hud(h.objective()+" | Hunger "+p.getFoodLevel()+"/20",h.progress(),h.detail(),h.fraction());
                if(id.equals(a.host)&&!a.requests.isEmpty())h=new Hud(h.objective(),h.progress(),h.detail()+" | "+a.requests.size()+" join requests: CONTROLS",h.fraction());
                showHud(p,h);
            }
        }
        for(UUID id:new ArrayList<>(active)){
            Player p=Bukkit.getPlayer(id);if(p==null)continue;
            // Repair state if another plugin cancelled or changed a boundary movement.
            if(!hub(p.getLocation())){exitZone(p);continue;}
            if(!membership.containsKey(id))showHud(p,ready?new Hud("MATH WORLD | Safe campus","Blue Geometry | Purple Fractions | Green Survival | Red Darts","Supply shed by beacon | Points "+points(id)+" | Gates lead outside",1):new Hud("MATH WORLD | Preparing campus","Wait in the beacon plaza","Challenge plots are being prepared",0));
        }
        for(Player p:world.getPlayers())if(hub(p.getLocation())&&!active.contains(p.getUniqueId()))enterZone(p);
    }
    @Override public boolean onCommand(CommandSender sender,Command command,String label,String[] args){
        if(!(sender instanceof Player p)){sender.sendMessage("Use /math as a player.");return true;}
        if(args.length==1&&args[0].equalsIgnoreCase("spawn")){
            if(!ready){msg(p,"Campus is still being built.");return true;}
            leavePlot(p);
            boolean wasActive=active.contains(p.getUniqueId());
            if(!wasActive&&!enterZone(p))return true;
            if(!teleport(p,lobby())&&!wasActive)exitZone(p);
            return true;
        }
        msg(p,"Only /math spawn is available.");return true;
    }
}
