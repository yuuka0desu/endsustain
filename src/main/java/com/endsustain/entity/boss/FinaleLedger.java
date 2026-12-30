package com.endsustain.entity.boss;

import java.io.*;
import java.nio.file.*;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.*;

/** One private pair of pipes per logical server. No game objects ever enter the I/O thread. */
final class FinaleLedger implements AutoCloseable {
    static final int OPEN=0, OBSERVE=1, CHECK=2, HIT=3, BLADE=4, FINISH=5, DISMISS=6, RELEASE=7;
    static final int ACTIVE=0, CURTAIN=1, CHEATED=2, DEAD=3, DISMISSED=4;
    record State(float hp, float max, long until, int mode) {}
    record View(double x,double y,double z,int dimension,int phase,int social,int action,int frame,
                int flags,float shownHp,float shownMax) {}
    static final int PULSE=13, RECEIPT=14, CLAIM=15, ACK=16, QUERY=17;
    static final int BLOCKED=0, ALLOWED=1, REVIEW=3, RESERVED=4, EXECUTED=5, MISSING=6, REPLAY=7;
    static final int DEATH_SLOT=-2, REWARD_SLOT=-1;
    static final UUID NONE=new UUID(0,0);
    record Binding(UUID encounter,UUID boss,UUID instance,UUID previous) {}
    record Operation(UUID token,UUID recipient,int slot,int count,String description) {
        static final Operation EMPTY=new Operation(NONE,NONE,0,0,"");
        static Operation mutation() { return new Operation(UUID.randomUUID(),NONE,0,0,""); }
    }
    record Reply(int code,State state,long revision,int progress,int stage,UUID last) {
        boolean accepted() { return code==ALLOWED; }
    }

    private final ExecutorService io=Executors.newSingleThreadExecutor(r -> {
        Thread t=new Thread(r,"EndSustain-Health-IPC");
        t.setDaemon(true);
        return t;
    });
    private final Path directory, executable;
    private final Process process;
    private final FinaleLedgerPipe pipe;
    private long sequence;

    FinaleLedger(Path world) throws IOException {
        Path root=world.toRealPath();
        String arch=System.getProperty("os.arch","").toLowerCase(Locale.ROOT);
        String platform=System.getProperty("os.name","").toLowerCase(Locale.ROOT);
        boolean win=platform.startsWith("windows");
        if ((!win && !platform.equals("linux")) || !(arch.equals("amd64") || arch.equals("x86_64")))
            throw new IOException("Unsupported EndSustain ledger platform: "+platform+"/"+arch);
        String resource="guard-"+(win ? "windows" : "linux")+"-amd64.bin";
        directory=Files.createTempDirectory("endsustain-health-");
        executable=directory.resolve(win ? "endsustain-health.exe" : "endsustain-health");
        try {
            try (var source=FinaleLedger.class.getResourceAsStream(resource)) {
                if (source==null) throw new IOException("Missing packaged "+resource);
                Files.copy(source,executable);
            }
            if (!win && !executable.toFile().setExecutable(true,true)) throw new IOException("No execute permission");
            pipe=new FinaleLedgerPipe(new ProcessBuilder(executable.toAbsolutePath().toString(),root.toString())
                    .directory(directory.toFile()).redirectError(ProcessBuilder.Redirect.INHERIT));
            process=pipe.process;
        } catch (IOException | RuntimeException failure) {
            cleanup();
            throw failure;
        }
    }

    long pid() { return process.pid(); }
    boolean alive() { return process.isAlive(); }
    synchronized Reply request(Binding id,long tick,int op,float amount,State seed,View view,Operation operation) throws IOException {
        long seq=++sequence;
        try {
            return io.submit(() -> exchange(seq,id,tick,op,amount,seed,view,operation))
                    .get(seq==1 ? 3000 : 250,TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            close();
            Thread.currentThread().interrupt();
            throw new IOException("Ledger interrupted",e);
        } catch (ExecutionException | TimeoutException | RejectedExecutionException e) {
            close();
            throw new IOException("Ledger did not confirm #"+seq,e);
        }
    }

    // Fixed-width, big-endian; see src/main/guard/main.go. The seed is used only on first OPEN.
    private static void uuid(DataOutputStream out,UUID id) throws IOException {
        out.writeLong(id.getMostSignificantBits()); out.writeLong(id.getLeastSignificantBits());
    }
    private Reply exchange(long seq,Binding id,long tick,int op,float amount,State seed,View v,Operation action) throws IOException {
        var payload=new ByteArrayOutputStream(710);
        var out=new DataOutputStream(payload);
        out.writeLong(seq); uuid(out,id.encounter);
        out.writeLong(tick); out.writeByte(op); out.writeFloat(amount);
        out.writeFloat(seed.hp); out.writeFloat(seed.max); out.writeLong(seed.until); out.writeByte(seed.mode);
        out.writeDouble(v.x); out.writeDouble(v.y); out.writeDouble(v.z);
        out.writeInt(v.dimension); out.writeInt(v.phase); out.writeInt(v.social); out.writeInt(v.action);
        out.writeInt(v.frame); out.writeInt(v.flags); out.writeFloat(v.shownHp); out.writeFloat(v.shownMax);
        uuid(out,id.boss); uuid(out,id.instance); uuid(out,id.previous); uuid(out,action.token); uuid(out,action.recipient);
        out.writeInt(action.slot); out.writeInt(action.count);
        byte[] text=action.description.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if (text.length>512) throw new IOException("Ledger manifest too long");
        out.write(java.util.Arrays.copyOf(text,512));
        out.flush();
        var in=pipe.exchange(seq,payload.toByteArray());
        if (in.readLong()!=seq) throw new IOException("Ledger reply out of order");
        int code=in.readUnsignedByte();
        State state=new State(in.readFloat(),in.readFloat(),in.readLong(),in.readUnsignedByte());
        long revision=in.readLong();
        int progress=in.readInt(), stage=in.readInt();
        UUID last=new UUID(in.readLong(),in.readLong());
        if (in.read()!=-1) throw new IOException("Trailing ledger reply data");
        if (code==2 || code>REPLAY || progress<0 || progress>80 || stage< -1 || stage>2 || revision<0
                || code!=REVIEW && code!=MISSING && (!Float.isFinite(state.max) || state.max<=0 || !Float.isFinite(state.hp)
                || state.hp<0 || state.hp>state.max || state.mode>DISMISSED || (state.hp==0)!=(state.mode==DEAD)
                || state.until<0 || revision==0 || op<RECEIPT && op!=RELEASE && state.mode<=CURTAIN && state.until>tick+30))
            throw new IOException("Invalid ledger reply #"+seq);
        return new Reply(code,state,revision,progress,stage,last);
    }

    private void cleanup() {
        try { Files.deleteIfExists(executable); Files.deleteIfExists(directory); }
        catch (IOException ignored) { directory.toFile().deleteOnExit(); executable.toFile().deleteOnExit(); }
    }
    private void afterExit() {
        try { process.getOutputStream().close(); } catch (IOException ignored) {}
        try { process.getInputStream().close(); } catch (IOException ignored) {}
        cleanup();
    }
    @Override public void close() {
        if (io.isShutdown()) return;
        io.shutdownNow();
        // Terminate the child before closing streams: a timed-out read may hold their locks.
        if (process.isAlive()) process.toHandle().destroyForcibly();
        try {
            if (process.waitFor(100,TimeUnit.MILLISECONDS)) { afterExit(); return; }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        process.onExit().thenRun(this::afterExit);
    }
}
