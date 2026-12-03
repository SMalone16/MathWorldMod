package org.pawling.mathworld;

import org.bukkit.*;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import java.io.*;
import java.nio.file.*;
import java.util.*;

// All calls on the server thread. A snapshot is written before replacing inventory.
// Restoration is idempotent until the snapshot has been deleted.
final class InventoryVault {
    private final Path dir;
    InventoryVault(Path dir) throws IOException {this.dir=dir;Files.createDirectories(dir);}
    private Path file(Player p){return dir.resolve(p.getUniqueId()+".yml");}
    boolean has(Player p){return Files.exists(file(p));}
    static void write(YamlConfiguration y,Path dest) throws IOException{
        Path tmp=Files.createTempFile(dest.getParent(),"save-",".tmp");
        try{y.save(tmp.toFile());try(var ch=java.nio.channels.FileChannel.open(tmp,StandardOpenOption.WRITE)){ch.force(true);}
            Files.move(tmp,dest,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(tmp);}
    }
    void enter(Player p) throws IOException{
        if(has(p))throw new IOException("Unrestored inventory snapshot");
        p.closeInventory();
        // A cursor stack is not part of PlayerInventory. Do not discard it.
        if(!p.getItemOnCursor().getType().isAir())throw new IOException("Empty your inventory cursor first");
        YamlConfiguration y=new YamlConfiguration();
        y.set("items",Arrays.asList(p.getInventory().getContents()));
        y.set("location",p.getLocation());
        y.set("mode",p.getGameMode().name());y.set("flight",p.getAllowFlight());y.set("flying",p.isFlying());
        y.set("food",p.getFoodLevel());y.set("saturation",p.getSaturation());y.set("exhaustion",p.getExhaustion());
        y.set("health",p.getHealth());y.set("level",p.getLevel());y.set("exp",p.getExp());y.set("total-exp",p.getTotalExperience());
        y.set("effects",new ArrayList<>(p.getActivePotionEffects()));y.set("slot",p.getInventory().getHeldItemSlot());
        write(y,file(p));
        p.getInventory().setContents(new ItemStack[p.getInventory().getContents().length]);p.setItemOnCursor(null);p.setGameMode(GameMode.SURVIVAL);
        p.setFlying(false);p.setAllowFlight(false);
        for(PotionEffect e:p.getActivePotionEffects())p.removePotionEffect(e.getType());
        p.setFoodLevel(20);p.setSaturation(0);p.setExhaustion(0);p.setLevel(0);p.setExp(0);p.setTotalExperience(0);
        p.saveData();
    }
    Location returnLocation(Player p) throws IOException{
        YamlConfiguration y=read(p);Location l=y.getLocation("location");
        if(l==null||l.getWorld()==null)throw new IOException("Original world missing");return l;
    }
    private YamlConfiguration read(Player p)throws IOException{
        YamlConfiguration y=new YamlConfiguration();
        try{y.load(file(p).toFile());}catch(Exception e){throw new IOException("Snapshot unreadable",e);}
        return y;
    }
    void restore(Player p) throws IOException{
        YamlConfiguration y=read(p);List<?> list=y.getList("items");
        if(list==null||list.size()!=p.getInventory().getContents().length)throw new IOException("Snapshot inventory invalid");
        ItemStack[] items=new ItemStack[list.size()];
        for(int i=0;i<items.length;i++){Object o=list.get(i);if(o!=null&&!(o instanceof ItemStack))throw new IOException("Invalid item");items[i]=(ItemStack)o;}
        p.closeInventory();p.setItemOnCursor(null);p.getInventory().setContents(new ItemStack[p.getInventory().getContents().length]);p.getInventory().setContents(items);
        p.getInventory().setHeldItemSlot(y.getInt("slot"));
        p.setGameMode(GameMode.valueOf(y.getString("mode","SURVIVAL")));
        p.setAllowFlight(y.getBoolean("flight"));p.setFlying(y.getBoolean("flying")&&p.getAllowFlight());
        for(PotionEffect e:p.getActivePotionEffects())p.removePotionEffect(e.getType());
        for(Object e:y.getList("effects",List.of()))if(e instanceof PotionEffect pe)p.addPotionEffect(pe);
        p.setHealth(Math.min(y.getDouble("health",20),p.getMaxHealth()));p.setFoodLevel(y.getInt("food",20));
        p.setSaturation((float)y.getDouble("saturation"));p.setExhaustion((float)y.getDouble("exhaustion"));
        p.setLevel(y.getInt("level"));p.setExp((float)y.getDouble("exp"));p.setTotalExperience(y.getInt("total-exp"));
        p.saveData();Files.delete(file(p));
    }
}
