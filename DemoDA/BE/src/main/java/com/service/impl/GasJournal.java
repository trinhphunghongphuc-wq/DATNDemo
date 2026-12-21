package com.service.impl;

import com.service.EvaluationService.GasJob;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.stream.Collectors;

/**
 * Một tác vụ Sepolia tại một thời điểm. Ghi kế hoạch trước RPC và ghi gas sau
 * khi kiểm tra TOÀN BỘ receipt của nhóm. Không giữ kết nối DB khi đợi mạng.
 */
@Component
public class GasJournal {
    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final ThreadLocal<Cursor> local = new ThreadLocal<>();

    public GasJournal(JdbcTemplate db, org.springframework.transaction.PlatformTransactionManager manager) {
        this.db = db;
        this.tx = new TransactionTemplate(manager);
    }

    private static final String STALE = "touched < CURRENT_TIMESTAMP - INTERVAL '15 minutes'";
    GasJob status() {
        return db.query("SELECT run_id,n,reps,done,CASE WHEN state='RUNNING' AND " + STALE
                + " THEN 'FAILED' ELSE state END FROM ct_gas_job WHERE slot=1",
                rs -> rs.next() ? new GasJob(rs.getString(1),rs.getString(5),
                        rs.getInt(2),rs.getInt(3),rs.getInt(4)) : new GasJob(null,"IDLE",0,0,0));
    }

    record Claim(GasJob job, String owner) {}
    Claim claim(GasJob job, boolean resume) {
        String owner = UUID.randomUUID().toString();
        int n;
        if (resume) {
            n = db.update("UPDATE ct_gas_job SET owner_id=?,state='RUNNING',touched=CURRENT_TIMESTAMP "
                    + "WHERE slot=1 AND run_id=? AND done=? AND (state='FAILED' OR (state='RUNNING' AND "
                    + STALE + "))",owner,job.runId(),job.completed());
        } else {
            n = db.update("""
                INSERT INTO ct_gas_job(slot,run_id,n,reps,state,owner_id) VALUES(1,?,?,?,'RUNNING',?)
                ON CONFLICT(slot) DO UPDATE SET run_id=excluded.run_id,n=excluded.n,reps=excluded.reps,
                    state='RUNNING',owner_id=excluded.owner_id,touched=CURRENT_TIMESTAMP,done=0,
                    payload=NULL,salts=NULL,config=NULL,next_nonce=NULL
                WHERE ct_gas_job.state='COMPLETED'
                """,job.runId(),job.recordCount(),job.repetitions(),owner);
        }
        if (n != 1) throw new IllegalStateException("Có lần đo chưa hoàn tất. Kiểm tra trạng thái và tiếp tục đúng Run ID.");
        return new Claim(job,owner);
    }

    private static final class Cursor {
        final Claim claim;
        int pos;
        Cursor(Claim c) { claim=c; }
    }
    void enter(Claim c) { local.set(new Cursor(c)); }
    void leave() { local.remove(); }
    boolean active() { return local.get()!=null; }
    private Cursor cursor() { return Objects.requireNonNull(local.get(),"Thiếu phiên đo"); }
    private String id() { return cursor().claim.job().runId(); }
    private void update(String assignments, Object... args) {
        var params = new ArrayList<Object>(Arrays.asList(args));
        params.add(id());
        params.add(cursor().claim.owner());
        if (db.update("UPDATE ct_gas_job SET touched=CURRENT_TIMESTAMP," + assignments
                + " WHERE slot=1 AND run_id=? AND owner_id=? AND state='RUNNING'",params.toArray()) != 1)
            throw new IllegalStateException("Phiên đo đã thay đổi. Dừng gửi.");
    }

    void failed(Claim c) {
        db.update("UPDATE ct_gas_job SET state='FAILED' WHERE run_id=? AND owner_id=? AND state='RUNNING'",
                c.job().runId(),c.owner());
    }
    private static String encode(List<String> items) {
        return items.stream().map(s->Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8)))
                .collect(Collectors.joining(","));
    }
    private static List<String> decode(String value) {
        return Arrays.stream(value.split(",",-1)).map(s->new String(Base64.getDecoder().decode(s),
                StandardCharsets.UTF_8)).collect(Collectors.toCollection(ArrayList::new));
    }

    record Inputs(List<String> records,List<String> salts) {}
    Inputs inputs(List<String> data,List<String> salts) {
        if (!active()) return new Inputs(data,salts);
        update("payload=COALESCE(payload,?),salts=COALESCE(salts,?)",encode(data),encode(salts));
        return db.queryForObject("SELECT payload,salts FROM ct_gas_job WHERE run_id=?",
                (r,i)->new Inputs(decode(r.getString(1)),decode(r.getString(2))),id());
    }

    BigInteger bind(String config) {
        update("config=COALESCE(config,?)",config);
        return db.queryForObject("SELECT config,next_nonce FROM ct_gas_job WHERE run_id=?",(r,i)->{
            if (!config.equals(r.getString(1))) throw new IllegalStateException("Cấu hình ví, mạng, hợp đồng hoặc nhóm đã đổi.");
            return r.getString(2)==null ? null : new BigInteger(r.getString(2));
        },id());
    }

    record Plan(BigInteger nonce, BigInteger price, String hashes, BigInteger gas) {}
    Plan read() {
        return db.query("SELECT first_nonce,price,hashes,gas FROM ct_gas_window WHERE run_id=? AND pos=?",
                r->r.next()?new Plan(new BigInteger(r.getString(1)),new BigInteger(r.getString(2)),
                        r.getString(3),r.getString(4)==null?null:new BigInteger(r.getString(4))):null,
                id(),cursor().pos);
    }
    void prepare(Plan p) {
        tx.executeWithoutResult(s->{
            update("state='RUNNING'");
            db.update("INSERT INTO ct_gas_window(run_id,pos,first_nonce,price,hashes) VALUES(?,?,?,?,?)",
                    id(),cursor().pos,p.nonce().toString(),p.price().toString(),p.hashes());
        });
    }
    void advance(int size) { cursor().pos+=size; }
    void confirm(int size, BigInteger next, BigInteger gas) {
        tx.executeWithoutResult(s->{
            update("next_nonce=?",next.toString());
            if (db.update("UPDATE ct_gas_window SET gas=? WHERE run_id=? AND pos=? AND gas IS NULL",
                    gas.toString(),id(),cursor().pos)!=1) throw new IllegalStateException("Nhóm đã thay đổi");
        });
        advance(size);
    }
    int completedRounds() {
        if (!active()) return 0;
        GasJob job = cursor().claim.job();
        int count = job.completed();
        cursor().pos = count * (2 * job.recordCount() + 1);
        return count;
    }

    void round(int index, Runnable saveSamples) {
        int expected = index * (2 * cursor().claim.job().recordCount() + 1);
        if (cursor().pos != expected) throw new IllegalStateException("Chưa đủ giao dịch của lượt đo.");
        // Không cho phép ghi tiến độ khi 3 mẫu của lượt đo chưa được lưu thành công.
        tx.executeWithoutResult(s -> {
            update("done=?", index);
            saveSamples.run();
        });
    }
    void finish(Runnable save) {
        if (!active()) { save.run(); return; }
        GasJob j=cursor().claim.job();
        if (cursor().pos!=(2*j.recordCount()+1)*j.repetitions())
            throw new IllegalStateException("Số giao dịch chưa đủ.");
        tx.executeWithoutResult(s->{
            update("state='COMPLETED',payload=NULL,salts=NULL");
            save.run();
        });
    }
}
