package org.pawling.mathworld;

import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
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
        world.setPVP(false);
        world.setGameRule(GameRule.DO_MOB_SPAWNING,true);
        getServer().getPluginManager().registerEvents(this,this);Objects.requireNonNull(getCommand("math")).setExecutor(this);
        int id=0;for(int z:new int[]{-48,48})for(int x:new int[]{-75,-25,25,75})plots.add(new Plot(++id,cx+x,cz+z,Kind.values()[(id-1)%4]));
        generate();getServer().getScheduler().runTaskTimer(this,this::tick,20,20);
        for(Player p:Bukkit.getOnlinePlayers())recover(p);
    }
    @Override public void onDisable(){if(vault==null)return;for(Player p:new ArrayList<>(Bukkit.getOnlinePlayers()))if(vault.has(p))exitZone(p);}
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
    private int gateStart(int offset){return offset>=-50&&offset<=-47?-50:offset>=50&&offset<=53?50:Integer.MIN_VALUE;}
    private void fenceColumn(int x,int z){
        boolean horizontal=z==cz-100||z==cz+99;
        int offset=horizontal?x-cx:z-cz, start=gateStart(offset);
        if(start!=Integer.MIN_VALUE){
            int gx=horizontal?cx+start:x,gz=horizontal?z:cz+start;
            int y=surface(gx,gz);
            // A level four-wide threshold and a short approach on both sides.
            for(int d=-1;d<=1;d++)pad(horizontal?x:x+d,horizontal?z+d:z,y,Material.STONE_BRICKS);
            set(x,y+1,z,Material.OAK_FENCE_GATE);
            Block b=world.getBlockAt(x,y+1,z);
            if(b.getBlockData() instanceof org.bukkit.block.data.type.Gate g){g.setFacing(horizontal?BlockFace.NORTH:BlockFace.EAST);b.setBlockData(g,false);}
        }else{
            int y=surface(x,z), high=y;
            for(int d:new int[]{-1,1}){
                int nx=horizontal?x+d:x,nz=horizontal?z:z+d;
                if(perimeter(nx,nz))high=Math.max(high,surface(nx,nz));
            }
            for(int h=y+1;h<=Math.min(world.getMaxHeight()-1,high+1);h++)set(x,h,z,Material.OAK_FENCE);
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
        final int[] index={0},plotIndex={0};
        getServer().getScheduler().runTaskTimer(this,task->{
            if(index[0]<boundary.size()){
                int limit=Math.min(boundary.size(),index[0]+64);
                for(;index[0]<limit;index[0]++){int[] p=boundary.get(index[0]);fenceColumn(p[0],p[1]);}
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
        a.changes.clear();a.built.clear();a.harvested.clear();
    }
    private boolean inWorld(Location l){return l!=null&&l.getWorld()==world;}
    private boolean hub(Location l){return inWorld(l)&&l.getBlockX()>=cx-100&&l.getBlockX()<cx+100&&l.getBlockZ()>=cz-100&&l.getBlockZ()<cz+100;}
    private Plot plot(Location l){for(Plot a:plots)if(a.contains(l))return a;return null;}
    private Rules.Cell cell(Block b){return new Rules.Cell(b.getX(),b.getY(),b.getZ());}
    private Block block(Rules.Cell c){return world.getBlockAt(c.x(),c.y(),c.z());}
    private void msg(Player p,String s){p.sendMessage("§a[MathWorld] §f"+s);}
    private void team(Plot a,String s){for(UUID id:a.members){Player p=Bukkit.getPlayer(id);if(p!=null)msg(p,s);}}
    private boolean teleport(Player p,Location l){transit.add(p.getUniqueId());try{return p.teleport(l);}finally{transit.remove(p.getUniqueId());}}
    private boolean enterZone(Player p){
        UUID id=p.getUniqueId();if(active.contains(id))return true;
        try{if(vault.has(p))vault.restore(p);vault.enter(p);active.add(id);msg(p,"Welcome to MathWorld! Walk to a colored challenge.");return true;}
        catch(Exception ex){getLogger().warning("Cannot enter campus: "+ex);if(vault.has(p))p.kickPlayer("Inventory recovery required. Rejoin with MathWorld enabled.");else msg(p,"Close your inventory before entering.");return false;}
    }
    private boolean exitZone(Player p){
        UUID id=p.getUniqueId();departing.add(id);
        try{leavePlot(p);if(vault.has(p))vault.restore(p);active.remove(id);return true;}
        catch(Exception e){getLogger().severe("Recovery required for "+id+": "+e);p.kickPlayer("MathWorld inventory recovery required. Rejoin with MathWorld enabled.");return false;}
        finally{departing.remove(id);}
    }
    private void recover(Player p){
        try{
            if(vault.has(p))vault.restore(p);
            if(!p.hasPlayedBefore()||p.getWorld().getName().equals("mathworld_classroom"))teleport(p,lobby());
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
        a.started=a.kind==Kind.GEOMETRY||a.kind==Kind.FRACTIONS;
        msg(p,"You host plot "+a.id+". "+a.task());msg(p,"Ring the doorbell to request access. Host: /math accept <name>, /math deny <name>.");
        if(a.kind==Kind.SURVIVAL)msg(p,"Invite teammates, then /math start. Each player gets 40 blocks of travel; no shed supplies inside.");
        if(a.kind==Kind.DARTS)msg(p,"/math practice or /math compete (10-second lobby). Stand behind yellow line.");
    }
    private void ring(Player p,Plot a){
        if(!active.contains(p.getUniqueId())||membership.containsKey(p.getUniqueId()))return;
        if(a.host==null){if(teleport(p,a.inside()))startPlot(p,a);return;}
        if(a.finished||(a.kind==Kind.SURVIVAL&&a.started)||(a.kind==Kind.DARTS&&a.started)){msg(p,"This round is already underway.");return;}
        long now=System.currentTimeMillis();Request old=a.requests.get(p.getUniqueId());
        if(old!=null&&old.expires()>now){msg(p,"Request already pending.");return;}
        a.requests.put(p.getUniqueId(),new Request(p.getUniqueId(),now+1000L*getConfig().getInt("request-seconds",30)));
        Player host=Bukkit.getPlayer(a.host);if(host!=null)msg(host,p.getName()+" wants to join plot "+a.id+". /math accept "+p.getName()+" or /math deny "+p.getName());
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
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void interact(PlayerInteractEvent e){
        Player p=e.getPlayer();if(e.getHand()!=EquipmentSlot.HAND||e.getAction()!=Action.RIGHT_CLICK_BLOCK)return;
        Block b=e.getClickedBlock();if(b==null||!hub(b.getLocation()))return;
        if(perimeter(b.getX(),b.getZ())&&b.getType()==Material.OAK_FENCE_GATE){e.setCancelled(true);gate(b);return;}
        if(!active.contains(p.getUniqueId())){e.setCancelled(true);return;}
        for(Plot a:plots)if(b.getX()==a.x+2&&b.getY()==Y+2&&b.getZ()==a.z+17){e.setCancelled(true);ring(p,a);return;}
        if(b.getX()==cx+12&&b.getY()==Y+2&&b.getZ()==cz+5){e.setCancelled(true);supplies(p);return;}
        Plot a=membership.get(p.getUniqueId());
        if(a!=null&&a.kind==Kind.SURVIVAL&&a.started&&a.editable(b)){
            if(b.getType()==Material.CRAFTING_TABLE||b.getType()==Material.OAK_DOOR)return;
            if(!a.built.contains(cell(b))&&(b.getType()==Material.OAK_LOG||b.getType()==Material.COBBLESTONE)){
                e.setCancelled(true);
                if(a.harvested.contains(cell(b))){msg(p,"Resource already collected.");return;}
                if(p.getInventory().addItem(new ItemStack(b.getType())).isEmpty()){a.harvested.add(cell(b));a.activity=System.currentTimeMillis();msg(p,"Collected "+b.getType().name().toLowerCase(Locale.ROOT).replace('_',' '));}
                else msg(p,"Inventory full.");
                return;
            }
        }
        if(b.getType().isInteractable()){e.setCancelled(true);}
    }
    private void supplies(Player p){
        Plot a=membership.get(p.getUniqueId());if(!active.contains(p.getUniqueId())||a!=null&&(a.kind==Kind.SURVIVAL||a.kind==Kind.DARTS)){msg(p,"Supplies are only available in the hub and building plots.");return;}
        Inventory inv=Bukkit.createInventory(null,36,"MathWorld Supplies");for(Material m:SUPPLIES)inv.addItem(new ItemStack(m,64));p.openInventory(inv);
    }
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void inventoryOpen(InventoryOpenEvent e){
        if(!(e.getPlayer() instanceof Player p)||!active.contains(p.getUniqueId()))return;
        if(e.getView().getTitle().equals("MathWorld Supplies"))return;
        var t=e.getInventory().getType();Plot a=membership.get(p.getUniqueId());
        if(t!=InventoryType.CRAFTING&&t!=InventoryType.PLAYER&&!(t==InventoryType.WORKBENCH&&a!=null&&a.kind==Kind.SURVIVAL&&a.started))e.setCancelled(true);
    }
    @EventHandler(priority=EventPriority.HIGHEST) public void click(InventoryClickEvent e){
        if(!(e.getWhoClicked() instanceof Player p)||!active.contains(p.getUniqueId()))return;
        if(e.getView().getTitle().equals("MathWorld Supplies")){e.setCancelled(true);if(e.getRawSlot()>=0&&e.getRawSlot()<e.getView().getTopInventory().getSize()&&e.getCurrentItem()!=null&&SUPPLIES.contains(e.getCurrentItem().getType()))p.getInventory().addItem(e.getCurrentItem().clone());}
        else if(e.getClick()==ClickType.DROP||e.getClick()==ClickType.CONTROL_DROP||e.getClick()==ClickType.CREATIVE)e.setCancelled(true);
    }
    @EventHandler public void drag(InventoryDragEvent e){if(e.getView().getTitle().equals("MathWorld Supplies"))e.setCancelled(true);}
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
    @EventHandler public void command(PlayerCommandPreprocessEvent e){
        if(e.getMessage().trim().equalsIgnoreCase("/math spawn"))return;
        if(!e.getPlayer().isOp()||active.contains(e.getPlayer().getUniqueId())){e.setCancelled(true);msg(e.getPlayer(),"Only /math spawn is available.");}
    }
    private int points(UUID id){return ledger.getInt("players."+id);}
    private void award(Plot a,Collection<UUID> winners,int amount){
        if(a.finished)return;
        String key="attempts."+a.attempt;if(ledger.contains(key)){a.finished=true;return;}
        Map<UUID,Integer> before=new HashMap<>();
        for(UUID id:winners){before.put(id,points(id));ledger.set("players."+id,points(id)+amount);}
        ledger.set(key,true);
        try{InventoryVault.write(ledger,pointsFile);a.finished=true;team(a,"Completed! +"+amount+" provisional achievement points for eligible players.");}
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
        if(competitive&&a.members.size()!=2){a.lobbyUntil=0;team(a,"No opponent joined. /math practice or /math compete again.");return;}
        if(!competitive&&a.members.size()!=1){team(a,"Practice is solo; use /math compete with your guest.");return;}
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
        team(a,(points==0?"Miss":hit.number()+" × "+hit.multiplier()+" = "+points)+" | "+rem+" − "+points+" | Remaining: "+after);
        if(points>rem){team(a,"Bust! Turn score restored.");nextTurn(a,true);return;}
        if(after==0){award(a,List.of(a.turn),a.competitive?15:5);if(a.finished)end(a,"Exact target reached!");else nextTurn(a,false);return;}
        if(--a.throwsLeft<=0)nextTurn(a,true);
    }
    private void tick(){
        // Fallback for entities loaded from disk or moved by other plugins.
        for(LivingEntity entity:world.getLivingEntities())if(entity instanceof Mob&&hub(entity.getLocation()))entity.remove();
        long now=System.currentTimeMillis();
        for(Shot s:new ArrayList<>(shots.values()))if(now-s.launched()>5000||!s.arrow().isValid()||!s.plot().contains(s.arrow().getLocation()))resolve(s,new Rules.Hit(0,0));
        for(Plot a:plots){if(a.host==null)continue;a.requests.values().removeIf(r->r.expires()<now);
            if(now-a.activity>1000L*Math.max(60,getConfig().getInt("idle-seconds",300))){end(a,"Idle timeout.");continue;}
            if(a.kind==Kind.DARTS&&a.lobbyUntil>0&&now>=a.lobbyUntil)beginDarts(a,true);
            if(a.kind==Kind.DARTS&&a.started&&!a.finished&&now>=a.deadline){Shot s=shots.remove(a.turn);if(s!=null)s.arrow().remove();team(a,"Turn timed out.");nextTurn(a,true);}
            for(UUID id:a.members){Player p=Bukkit.getPlayer(id);if(p==null)continue;String status=a.task();
                if(a.kind==Kind.SURVIVAL&&a.started)status+=" | Hunger "+p.getFoodLevel()+"/20";
                if(a.kind==Kind.DARTS&&a.started)status="Remaining "+a.scores.get(id)+" | "+(id.equals(a.turn)?"YOUR TURN ("+a.throwsLeft+")":"Opponent's turn");
                p.sendActionBar(Component.text(status));}
        }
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
        msg(p,"Command not available in this challenge.");return true;
    }
}
