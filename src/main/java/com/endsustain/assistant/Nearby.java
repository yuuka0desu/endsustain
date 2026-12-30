package com.endsustain.assistant;

import com.endsustain.EndSustain;
import java.util.*;
import java.util.function.Predicate;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.player.EntityItemPickupEvent;
import net.minecraftforge.items.wrapper.PlayerMainInvWrapper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.entity.*;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.common.ForgeHooks;
import net.minecraftforge.common.capabilities.ForgeCapabilities;
import net.minecraftforge.eventbus.api.Event;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.ItemHandlerHelper;
import net.minecraftforge.items.wrapper.InvWrapper;
import net.minecraftforge.registries.ForgeRegistries;
import top.theillusivec4.curios.api.CuriosApi;

/** One synchronous request on the level thread. Never hold capabilities between ticks. */
public final class Nearby {
    public static final int RADIUS=32;
    static final int MAX_PLAN_SLOTS=16384;
    private final ServerPlayer owner;
    private final ServerLevel level;
    private final List<BlockEntity> blocks=new ArrayList<>();
    private final List<LevelChunk> chunks=new ArrayList<>();
    private final List<Slot> slots=new ArrayList<>();
    private final Set<Object> networks=new HashSet<>(), bags=new HashSet<>();
    private final Set<IItemHandler> seen=Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<Block,Optional<BlockPos>> stations=new HashMap<>();
    private record Slot(BlockEntity source,IItemHandler handler,int index,ItemStack sample,ItemEntity drop) {
        Slot(BlockEntity source,IItemHandler handler,int index,ItemStack sample) {
            this(source,handler,index,sample,null);
        }
        Slot(ItemEntity drop) {
            this(null,null,-1,drop.getItem().copy(),drop);
        }
    }
    private record Debit(Slot slot,ItemStack actual) {}

    public Nearby(ServerPlayer owner) {
        this.owner=owner; this.level=owner.serverLevel();
        var center=owner.blockPosition();
        for (int x=(center.getX()-RADIUS)>>4;x<=(center.getX()+RADIUS)>>4;x++)
            for (int z=(center.getZ()-RADIUS)>>4;z<=(center.getZ()+RADIUS)>>4;z++) {
                var chunk=level.getChunkSource().getChunkNow(x,z);
                if (chunk==null) continue;
                chunks.add(chunk);
                for (var be:List.copyOf(chunk.getBlockEntities().values()))
                    if (!be.isRemoved() && inRange(owner,be.getBlockPos())) blocks.add(be);
            }
        blocks.sort(Comparator.comparingDouble(be->be.getBlockPos().distSqr(center)));
        blocks.removeIf(be->!allowed(owner,be.getBlockPos()));
        for (var be:blocks) collect(be);
        for (int i=0;i<owner.getInventory().getContainerSize();i++) bag(owner.getInventory().getItem(i),null);
        CuriosApi.getCuriosInventory(owner).ifPresent(h->{
            var worn=h.getEquippedCurios();
            for(int i=0;i<worn.getSlots();i++) bag(worn.getStackInSlot(i),null);
        });
        // Preserve existing storage priority. Main inventory includes hotbar, not armor or offhand.
        add(new PlayerMainInvWrapper(owner.getInventory()),null,false);
        var drops=level.getEntitiesOfClass(ItemEntity.class,owner.getBoundingBox().inflate(RADIUS),this::availableDrop);
        drops.sort(Comparator.comparingDouble(drop->owner.distanceToSqr(drop)));
        for (var drop:drops) slots.add(new Slot(drop));
    }

    private boolean availableDrop(ItemEntity drop) {
        if (owner.serverLevel()!=level || !owner.isAlive() || owner.isSpectator() || drop.level()!=level
                || !drop.isAlive() || drop.getItem().isEmpty() || drop.hasPickUpDelay()
                || owner.distanceToSqr(drop)>RADIUS*RADIUS) return false;
        var pos=drop.blockPosition();
        if (!level.hasChunkAt(pos) || !level.getWorldBorder().isWithinBounds(pos) || !level.mayInteract(owner,pos)) return false;
        // In 1.20.1 getOwner() resolves the thrower, not the UUID restricting pickup.
        CompoundTag data=new CompoundTag();
        drop.addAdditionalSaveData(data);
        return data.getShort("PickupDelay")==0 && (!data.contains("Owner")
                || (data.hasUUID("Owner") && owner.getUUID().equals(data.getUUID("Owner"))));
    }

    private boolean authorizeDrops(int[] indexes) {
        Set<ItemEntity> checked=Collections.newSetFromMap(new IdentityHashMap<>());
        for (int index:indexes) {
            Slot slot=slots.get(index);
            ItemEntity drop=slot.drop;
            if (drop==null || !checked.add(drop)) continue;
            if (!availableDrop(drop) || !ItemStack.matches(drop.getItem(),slot.sample)) return false;
            // No events while scanning or simulating. A mod may cancel or handle pickup itself.
            var event=new EntityItemPickupEvent(owner,drop);
            if (MinecraftForge.EVENT_BUS.post(event) || event.getResult()!=Event.Result.DEFAULT
                    || !availableDrop(drop) || !ItemStack.matches(drop.getItem(),slot.sample)) return false;
        }
        return true;
    }
    private static boolean inRange(ServerPlayer player,BlockPos pos) {
        return player.isAlive() && !player.isSpectator() && player.blockPosition().distSqr(pos)<=RADIUS*RADIUS
                && player.serverLevel().hasChunkAt(pos) && player.serverLevel().getWorldBorder().isWithinBounds(pos);
    }
    public static boolean allowed(ServerPlayer p,BlockPos pos) {
        var world=p.serverLevel();
        if (!inRange(p,pos) || !world.mayInteract(p,pos) || !p.mayBuild()) return false;
        var be=world.getBlockEntity(pos);
        if (be instanceof RandomizableContainerBlockEntity c && c.saveWithoutMetadata().contains("LootTable")) return false;
        if (be instanceof BaseContainerBlockEntity c && !c.canOpen(p)) return false;
        var hit=new BlockHitResult(Vec3.atCenterOf(pos),Direction.UP,pos,false);
        var interaction=ForgeHooks.onRightClickBlock(p,InteractionHand.MAIN_HAND,pos,hit);
        return !interaction.isCanceled() && interaction.getUseBlock()!=Event.Result.DENY;
    }
    public List<BlockEntity> blocks() { return Collections.unmodifiableList(blocks); }
    /** Workbenches and cutters have no block entity. Skip sections by their palette. */
    public Optional<BlockPos> station(Block block) {
        return stations.computeIfAbsent(block,b->{
            var center=owner.blockPosition();
            for (var chunk:chunks) {
                var sections=chunk.getSections();
                for (int i=0;i<sections.length;i++) {
                    int y=SectionPos.sectionToBlockCoord(chunk.getSectionYFromSectionIndex(i));
                    if (y>center.getY()+RADIUS || y+15<center.getY()-RADIUS || sections[i].hasOnlyAir()
                            || !sections[i].maybeHas(s->s.is(b))) continue;
                    for (int j=0;j<4096;j++) {
                        int sx=j&15,sy=j>>8,sz=(j>>4)&15;
                        if (!sections[i].getBlockState(sx,sy,sz).is(b)) continue;
                        BlockPos pos=chunk.getPos().getBlockAt(sx,y+sy,sz);
                        if (allowed(owner,pos)) return Optional.of(pos);
                    }
                }
            }
            return Optional.empty();
        });
    }
    private void collect(BlockEntity be) {
        var state=be.getBlockState(); var pos=be.getBlockPos();
        try {
            if (GuideRs.isRs(be)) { add(GuideRs.open(owner,be,networks),be,false); return; }
            var key=ForgeRegistries.BLOCKS.getKey(state.getBlock());
            if (key==null || be instanceof AbstractFurnaceBlockEntity || be instanceof BrewingStandBlockEntity
                    || be instanceof CampfireBlockEntity || be instanceof EnderChestBlockEntity
                    || key.getNamespace().equals("ironfurnaces") || key.getPath().contains("cooking_pot")
                    || key.getPath().contains("altar") || key.getPath().contains("pedestal")) return;
            if (be instanceof ChestBlockEntity chest && state.getBlock() instanceof ChestBlock) {
                // Forge's double-chest capability could otherwise reach through the range boundary.
                if (ChestBlock.isChestBlockedAt(level,pos)) return;
                if (state.getValue(ChestBlock.TYPE)!=ChestType.SINGLE) {
                    var other=pos.relative(ChestBlock.getConnectedDirection(state));
                    if (!allowed(owner,other) || ChestBlock.isChestBlockedAt(level,other)) return;
                }
                add(new InvWrapper(chest),be,true); return;
            }
            if (key.getNamespace().equals("sophisticatedbackpacks")) {
                Object wrapper=be.getClass().getMethod("getBackpackWrapper").invoke(be);
                if (!newBag(wrapper)) return;
            }
            // Avoid treating arbitrary crafting stations, equipped items, filters or displays as storage.
            if (!(be instanceof BaseContainerBlockEntity) && !key.getPath().matches(".*(chest|barrel|crate|drawer|backpack|shulker|storage_box|cabinet|vault|container).*")
                    && !key.getNamespace().equals("sophisticatedstorage")) return;
            IItemHandler h=be.getCapability(ForgeCapabilities.ITEM_HANDLER).orElse(null);
            if (h==null) for (var side:Direction.values()) {
                h=be.getCapability(ForgeCapabilities.ITEM_HANDLER,side).orElse(null); if (h!=null) break;
            }
            add(h,be,true);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            EndSustain.LOGGER.debug("小蘸酱跳过不兼容的存储 {}",pos,e);
        }
    }
    private boolean newBag(Object wrapper) throws ReflectiveOperationException {
        var id=(Optional<?>)wrapper.getClass().getMethod("getContentsUuid").invoke(wrapper);
        return id.isPresent() && bags.add(id.get());
    }
    private void bag(ItemStack stack,BlockEntity source) {
        if (stack.isEmpty()) return;
        var key=ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (key==null || !key.getNamespace().equals("sophisticatedbackpacks") || !key.getPath().endsWith("backpack")) return;
        try {
            var cls=Class.forName("net.p3pp3rf1y.sophisticatedbackpacks.api.CapabilityBackpackWrapper");
            var cap=(net.minecraftforge.common.capabilities.Capability<?>)cls.getMethod("getCapabilityInstance").invoke(null);
            var wrapper=stack.getCapability(cap).orElse(null);
            if (wrapper!=null && newBag(wrapper)) add((IItemHandler)wrapper.getClass().getMethod("getInventoryForInputOutput").invoke(wrapper),source,false);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            EndSustain.LOGGER.debug("无法读取精妙背包",e);
        }
    }
    private void add(IItemHandler handler,BlockEntity source,boolean discoverBags) {
        if (handler==null || !seen.add(handler)) return;
        int count=Math.min(65536,handler.getSlots());
        for (int i=0;i<count;i++) {
            ItemStack view=handler.getStackInSlot(i);
            if (view.isEmpty()) continue;
            var item=GuideRs.sample(handler,i,view);
            if (item.isEmpty() || !ItemStack.isSameItemSameTags(item,view)) continue;
            if (discoverBags) bag(view,source);
            slots.add(new Slot(source,handler,i,item.copy()));
        }
    }
    public List<ItemStack> items() {
        Map<net.minecraft.world.item.Item,List<ItemStack>> unique=new LinkedHashMap<>();
        for (Slot slot:slots) {
            var list=unique.computeIfAbsent(slot.sample.getItem(),k->new ArrayList<>());
            if (list.stream().noneMatch(i->ItemStack.isSameItemSameTags(i,slot.sample))) list.add(slot.sample.copyWithCount(1));
        }
        return unique.values().stream().flatMap(Collection::stream).toList();
    }
    /** Counted copies of extractable stacks. Unlike items(), never collapses two source slots. */
    List<ItemStack> stock() {
        return slots.stream().limit(MAX_PLAN_SLOTS+1L).map(slot -> slot.sample.copy()).toList();
    }
    public Take take(List<Ingredient> needs) { return takeMatching(needs); }
    public Take takeExact(List<ItemStack> needs) {
        List<Predicate<ItemStack>> exact=new ArrayList<>();
        for (var stack:needs) {
            if (stack.isEmpty() || stack.getCount()>256-exact.size()) return null;
            for (int i=0;i<stack.getCount();i++) exact.add(s->ItemStack.isSameItemSameTags(s,stack));
        }
        return takeMatching(exact);
    }
    private int[] allocate(List<? extends Predicate<ItemStack>> needs) {
        if (needs.isEmpty() || needs.size()>256) return null;
        return Allocation.plan(needs.size(),slots.stream().mapToInt(s->s.sample.getCount()).toArray(),
                (i,j)->needs.get(i).test(slots.get(j).sample));
    }
    List<ItemStack> simulate(List<? extends Predicate<ItemStack>> needs) {
        var indexes=allocate(needs);
        if (indexes==null) return null;
        return Arrays.stream(indexes).mapToObj(i->slots.get(i).sample.copyWithCount(1)).toList();
    }
    public Take takeMatching(List<? extends Predicate<ItemStack>> needs) {
        return extract(allocate(needs));
    }
    /** Exact, already grouped server plan. Allocate once, without expanding into overlapping predicates. */
    Take takePlan(List<CraftPlanner.Amount<GuideFlow.Key>> debit) {
        Map<GuideFlow.Key,Integer> left=new HashMap<>();
        int total=0;
        for (var amount:debit) {
            if (amount.count()>CraftPlanner.MAX_INPUTS-total || left.put(amount.item(),amount.count())!=null) return null;
            total+=amount.count();
        }
        if (total==0) return null;
        int[] indexes=new int[total];
        int n=0;
        for (int i=0;i<slots.size() && n<total;i++) {
            var sample=slots.get(i).sample;
            var key=new GuideFlow.Key(sample);
            int need=left.getOrDefault(key,0);
            if (need<=0) continue;
            int count=Math.min(need,sample.getCount());
            Arrays.fill(indexes,n,n+count,i);
            n+=count;
            left.put(key,need-count);
        }
        return n==total ? extract(indexes) : null;
    }
    private Take extract(int[] indexes) {
        if (committed || indexes==null || !authorizeDrops(indexes)) return null;
        var result=new Take(); boolean valid=false;
        try {
            Set<BlockEntity> checked=Collections.newSetFromMap(new IdentityHashMap<>());
            for (int i=0;i<indexes.length;i++) {
                int index=indexes[i];
                var slot=slots.get(index); var source=slot.source;
                // Coalesce adjacent units, never exceeding a normal stack in a single debit/refund.
                int count=1, limit=Math.min(64,slot.sample.getMaxStackSize());
                while (count<limit && i+1<indexes.length && indexes[i+1]==index) { i++; count++; }
                if (slot.drop!=null) {
                    if (!availableDrop(slot.drop)) return null;
                    var live=slot.drop.getItem();
                    if (!ItemStack.isSameItemSameTags(live,slot.sample)) return null;
                    // Keep the entity (including its UUID, age and owner) until the operation commits.
                    if (live.getCount()<count) return null;
                    var portion=live.copyWithCount(count);
                    slot.drop.setItem(live.getCount()==count ? ItemStack.EMPTY : live.copyWithCount(live.getCount()-count));
                    result.debits.add(new Debit(slot,portion));
                    continue;
                }
                if (source!=null && checked.add(source) && (source.isRemoved() || !allowed(owner,source.getBlockPos())
                        || level.getBlockEntity(source.getBlockPos())!=source)) return null;
                var sim=slot.handler.extractItem(slot.index,count,true);
                if (sim.getCount()!=count || !ItemStack.isSameItemSameTags(sim,slot.sample)) return null;
                var got=slot.handler.extractItem(slot.index,count,false);
                if (!got.isEmpty()) result.debits.add(new Debit(slot,got.copy()));
                if (got.getCount()!=count || !ItemStack.isSameItemSameTags(got,slot.sample)) return null;
                if (source!=null) source.setChanged();
            }
            valid=true; return result;
        } finally { if (!valid) result.close(); }
    }
    private boolean committed;
    boolean committed() { return committed; }
    public final class Take implements AutoCloseable {
        private final List<Debit> debits=new ArrayList<>();
        private boolean closed;
        private Take() {}
        public List<ItemStack> items() {
            var units=new ArrayList<ItemStack>();
            for (var debit:debits) for (int i=0;i<debit.actual.getCount();i++) units.add(debit.actual.copyWithCount(1));
            return List.copyOf(units);
        }
        public void commit() {
            if (closed) return;
            committed=true;
            closed=true;
            for (Debit debit:debits) {
                ItemEntity drop=debit.slot.drop;
                if (drop!=null && !drop.isRemoved() && drop.getItem().isEmpty()) drop.discard();
            }
        }
        @Override public void close() {
            if (closed) return;
            closed=true;
            for (int i=debits.size()-1;i>=0;i--) {
                Debit d=debits.get(i); Slot s=d.slot; ItemStack rest=d.actual;
                if (s.drop!=null) {
                    var live=s.drop.getItem();
                    if (s.drop.isAlive() && s.drop.level()==level && (live.isEmpty()
                            || (ItemStack.isSameItemSameTags(live,rest) && live.getCount()<s.sample.getCount()))) {
                        s.drop.setItem(rest.copyWithCount(live.getCount()+rest.getCount()));
                        continue;
                    }
                } else if (s.source==null || !s.source.isRemoved()) {
                    try {
                        rest=s.handler.insertItem(s.index,rest,false);
                        if (!rest.isEmpty()) rest=ItemHandlerHelper.insertItemStacked(s.handler,rest,false);
                        if (s.source!=null) s.source.setChanged();
                    } catch (RuntimeException e) { EndSustain.LOGGER.warn("小蘸酱退料：源容器无法接收",e); }
                }
                if (!rest.isEmpty()) give(owner,rest);
            }
        }
    }
    public static void give(ServerPlayer p, ItemStack stack) {
        if (stack.isEmpty()) return;
        // Inventory.add silently voids the remainder for creative players. Use the actual main slots instead.
        var main = new net.minecraftforge.items.wrapper.PlayerMainInvWrapper(p.getInventory());
        ItemStack rest = ItemHandlerHelper.insertItemStacked(main,stack,false);
        if (!rest.isEmpty()) { var drop=p.drop(rest,false); if (drop!=null) drop.setTarget(p.getUUID()); }
        p.inventoryMenu.broadcastChanges();
    }
}
