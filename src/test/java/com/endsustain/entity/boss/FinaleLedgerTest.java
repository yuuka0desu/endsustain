package com.endsustain.entity.boss;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import static com.endsustain.entity.boss.FinaleLedger.*;
import static com.endsustain.entity.boss.FinaleHealth.*;

/** Run the packaged binary against an ephemeral world, including real process replacement. */
public final class FinaleLedgerTest {
    private static final State INITIAL=new State(120000,120000,0,ACTIVE);
    private static final View VIEW=new View(1,2,3,42,0,2,5,8,0,120000,120000);
    private static final View END=new View(1,2,3,42,0,2,8,80,32,1,120000);
    private static void require(boolean ok) { if (!ok) throw new AssertionError(); }
    private static Binding fresh() { return new Binding(UUID.randomUUID(),UUID.randomUUID(),UUID.randomUUID(),NONE); }
    private static Binding restore(Binding b) { return new Binding(b.encounter(),b.boss(),UUID.randomUUID(),NONE); }
    private static Reply send(FinaleLedger p,Binding b,long tick,int op,float amount) throws Exception {
        return p.request(b,tick,op,amount,INITIAL,VIEW,Operation.mutation());
    }
    private static void callbacks() throws Exception {
        Object cause=new Object();
        var grant=new FinaleSettlement(cause);
        require(!grant.accepts(new Object()) && grant.accepts(cause));
        require(!grant.enterLoot() && !grant.claimScore() && !grant.claimReward() && !grant.claimExperience() && !grant.claimProgress());
        require(grant.enterDeath() && !grant.enterDeath());
        require(grant.claimProgress() && !grant.claimProgress() && grant.claimScore() && !grant.claimScore());
        require(grant.enterLoot() && !grant.enterLoot() && !grant.enterDelivery());
        var foreign=new java.util.concurrent.FutureTask<Boolean>(() -> grant.accepts(cause) || grant.claimReward() || grant.claimExperience());
        new Thread(foreign).start();
        require(!foreign.get() && grant.claimExperience() && !grant.claimExperience());
        require(grant.claimReward() && !grant.claimReward() && grant.enterDelivery() && !grant.enterDelivery());
    }
    private static void weaponExemptions(FinaleLedger ledger) throws Exception {
        float excess = 1.0E11F;
        Binding terminal = fresh(), family = fresh(), ordinary = fresh();
        for (var id : new Binding[]{terminal, family, ordinary}) require(send(ledger,id,0,OPEN,0).accepted());
        require(send(ledger,terminal,1,CHECK_BLADE,excess).accepted());
        require(send(ledger,terminal,1,AFTER_HURT,excess).accepted());
        var end = send(ledger,terminal,1,BLADE,excess);
        require(end.accepted() && end.state().mode()==CURTAIN && end.state().hp()==1);
        require(send(ledger,family,1,CHECK_HEAVY,excess).accepted());
        require(send(ledger,family,1,AFTER_HURT,excess).accepted());
        var capped = send(ledger,family,1,HIT,excess);
        require(!capped.accepted() && capped.state().equals(INITIAL));
        require(send(ledger,family,2,CHECK_HEAVY,1200).accepted());
        require(send(ledger,family,2,AFTER_HURT,1200).accepted());
        require(send(ledger,family,2,HIT,1200).state().hp()==118800);
        require(!send(ledger,family,3,CHECK_BLADE,excess).accepted());
        require(send(ledger,family,32,CHECK,excess).state().mode()==CHEATED);
        require(send(ledger,ordinary,1,CHECK,excess).state().mode()==CHEATED);
    }
    private static void restart(Path root) throws Exception {
        Binding b=fresh(), next=restore(b), ritual=fresh();
        UUID player=UUID.randomUUID();
        Operation strike=Operation.mutation();
        Operation death=new Operation(UUID.randomUUID(),player,DEATH_SLOT,1,"death");
        Operation prize=new Operation(UUID.randomUUID(),player,REWARD_SLOT,4,"core,books,halo");
        Operation first=new Operation(UUID.randomUUID(),player,0,2,"items:0,1");
        Operation second=new Operation(UUID.randomUUID(),player,1,2,"items:0,1");
        var p=new FinaleLedger(root);
        try (p) {
            require(p.pid()!=ProcessHandle.current().pid());
            weaponExemptions(p);
            require(send(p,b,0,OPEN,0).state().equals(INITIAL));
            require(send(p,b,1,CHECK,480).accepted());
            require(send(p,b,1,AFTER_HURT,480).accepted());
            require(p.request(b,1,HIT,480,INITIAL,VIEW,strike).state().equals(new State(119520,120000,31,ACTIVE)));
            for (int t=1;t<31;t++) require(!send(p,b,t,CHECK,99).accepted());
        }
        require(!p.alive());
        try (var q=new FinaleLedger(root)) {
            var opened=send(q,next,20,OPEN,0);
            require(opened.last().equals(strike.token()) && opened.state().hp()==119520);
            require(!q.request(next,20,HIT,480,INITIAL,VIEW,strike).accepted());
            require(!send(q,next,30,CHECK,11).accepted());
            require(send(q,next,31,CHECK_BLADE,120000).accepted());
            require(send(q,next,31,AFTER_HURT,120000).accepted());
            require(send(q,next,31,BLADE,120000).state().mode()==CURTAIN);
            for (int i=1;i<=40;i++) require(q.request(next,31+i,PULSE,0,INITIAL,END,Operation.EMPTY).progress()==i);
            require(!q.request(next,111,FINISH,0,INITIAL,END,death).accepted());
            require(send(q,next,112,RELEASE,0).accepted());
        }
        Binding last=restore(b);
        try (var q=new FinaleLedger(root)) {
            require(send(q,last,40,OPEN,0).progress()==40);
            for (int i=41;i<=80;i++) require(q.request(last,i,PULSE,0,INITIAL,END,Operation.EMPTY).progress()==i);
            require(q.request(last,80,FINISH,0,INITIAL,END,death).accepted());
            require(q.request(last,80,CLAIM,0,INITIAL,END,prize).accepted());
            // Crash after authorization, before inventory save / callback receipt.
        }
        try (var q=new FinaleLedger(root)) {
            require(!send(q,b,1,OPEN,0).accepted());
            require(q.request(b,1,CLAIM,0,INITIAL,VIEW,prize).code()==RESERVED);
            require(!send(q,b,1,DISMISS,0).accepted());
            var ritualView=new View(1,2,3,42,0,2,5,8,257,120000,120000);
            require(q.request(ritual,1,OPEN,0,INITIAL,ritualView,Operation.EMPTY).accepted());
            require(q.request(ritual,1,RECEIPT,0,INITIAL,ritualView,first).accepted());
            require(send(q,ritual,2,CHECK,108001).state().mode()==CHEATED);
            require(q.request(ritual,2,CLAIM,0,INITIAL,VIEW,first).accepted());
            q.request(ritual,2,ACK,0,INITIAL,VIEW,first); // discard response deliberately
        }
        try (var q=new FinaleLedger(root)) {
            require(q.request(ritual,1,CLAIM,0,INITIAL,VIEW,first).code()==EXECUTED);
            require(q.request(ritual,1,CLAIM,0,INITIAL,VIEW,second).accepted());
            require(q.request(ritual,1,QUERY,0,INITIAL,VIEW,second).code()==RESERVED);
            require(!q.request(ritual,1,CLAIM,0,INITIAL,VIEW,prize).accepted());
            var dismissed=fresh();
            require(send(q,dismissed,3,OPEN,0).accepted() && send(q,dismissed,3,DISMISS,0).accepted());
            require(!send(q,restore(dismissed),0,OPEN,0).accepted());
            for (int review:new int[]{64,128}) {
                var fault=new View(1,2,3,42,1,2,5,8,review,120000,120000);
                var incident=q.request(fresh(),113,OPEN,0,INITIAL,fault,Operation.EMPTY);
                require(!incident.accepted() && incident.state().mode()==CHEATED);
            }
        }
    }
    public static void main(String[] args) throws Exception {
        callbacks();
        require(!FinaleHealth.exceedsSingleHitLimit(120000f,108000f));
        require(FinaleHealth.exceedsSingleHitLimit(120000f,Math.nextUp(108000f)));
        require(FinaleHealth.exceedsSingleHitLimit(120000f,0f));
        require(FinaleHealth.exceedsSingleHitLimit(120000f,Float.NaN));
        int missed=0;
        for (int i=0;i<1200;i++) missed=FinaleHeartbeat.next(missed,true,false,false,false);
        require(missed==0);
        for (int i=0;i<6;i++) missed=FinaleHeartbeat.next(missed,true,true,false,false);
        require(missed==FinaleHeartbeat.LIMIT);
        require(FinaleHeartbeat.next(missed,true,true,false,true)==0);
        require(FinaleHeartbeat.next(missed,false,true,false,false)==0);
        require(FinaleHeartbeat.next(missed,true,true,true,false)==0);
        var root=Files.createTempDirectory("endsustain test world ");
        try { restart(root); }
        finally {
            try (var paths=Files.walk(root)) {
                for (var path:paths.sorted(java.util.Comparator.reverseOrder()).toList()) Files.delete(path);
            }
        }
        System.out.println("Finale external ledger: encrypted IPC, restart, rollback, immunity, curtain, lost receipts and exits passed");
    }
}
