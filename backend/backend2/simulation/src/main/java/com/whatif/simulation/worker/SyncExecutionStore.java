package com.whatif.simulation.worker;

import com.whatif.common.error.ApiErrorCode;
import com.whatif.simulation.persistence.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import javax.sql.DataSource;
import java.sql.*;
import java.time.*;
import java.util.Optional;

/** Short CAS statements; one dedicated autocommit connection for an advisory lock, never a long transaction. */
@Repository
public class SyncExecutionStore {
    private static final long LOCK=72735041L; // Deliberately serializes ALL sync endpoints sharing this DB.
    private final DataSource source;private final JdbcTemplate jdbc;private final SimulationRepository simulations;
    public SyncExecutionStore(DataSource source,SimulationRepository simulations){this.source=source;this.jdbc=new JdbcTemplate(source);this.simulations=simulations;}
    public final class Gate implements AutoCloseable {
        private final Connection connection;
        Gate(Connection c){connection=c;}
        boolean blocked(String id){
            Integer n=jdbc.queryForObject("select count(*) from simulation where simulation_id<>? and ai_request_jsonb->'_sync'->>'state' in ('SENT','UNCERTAIN')",Integer.class,id);
            return n==null||n>0;
        }
        public void close(){try{try(var s=connection.createStatement()){s.execute("select pg_advisory_unlock("+LOCK+")");}}catch(SQLException ignored){}finally{try{connection.close();}catch(SQLException ignored){}}}
    }
    Gate tryGate(){
        Connection c=null;
        try{c=source.getConnection();c.setAutoCommit(true);
            try(var s=c.createStatement();var r=s.executeQuery("select pg_try_advisory_lock("+LOCK+")")){
                r.next();if(r.getBoolean(1))return new Gate(c);
            }c.close();return null;
        }catch(SQLException e){if(c!=null)try{c.close();}catch(SQLException ignored){}throw new IllegalStateException("Sync endpoint gate unavailable",e);}
    }
    Duration remaining(SimulationRow row){
        Long millis=jdbc.queryForObject("select greatest(0,(extract(epoch from (deadline_at-now()))*1000)::bigint) from simulation where simulation_id=?",Long.class,row.simulationId());
        return Duration.ofMillis(millis==null?0:millis);
    }
    Optional<SimulationRow> saveSnapshot(SimulationRow owned,SyncExecutionSnapshot snapshot,boolean saving){
        int n=jdbc.update("""
            update simulation set ai_request_jsonb=cast(? as jsonb),status='RUNNING',progress=?,current_step=?,
              version=version+1,updated_at=greatest(updated_at,now())
            where simulation_id=? and version=? and status in ('QUEUED','RUNNING') and lease_until>now() and deadline_at>now()
            """,snapshot.toString(),saving?95:10,saving?"SAVE_RESULT":"PREDICT",owned.simulationId(),owned.version());
        return n==1?simulations.findById(owned.simulationId()).filter(r->r.version()==owned.version()+1):Optional.empty();
    }
    boolean fail(SimulationRow owned,SyncExecutionSnapshot snapshot,ApiErrorCode code){
        return jdbc.update("""
            update simulation set ai_request_jsonb=cast(? as jsonb),status='FAILED',current_step=null,failed_step=?,
              error_jsonb=cast(? as jsonb),dispatch_state='DONE',lease_until=null,version=version+1,updated_at=greatest(updated_at,now())
            where simulation_id=? and version=? and status in ('QUEUED','RUNNING') and lease_until>now()
            """,snapshot.toString(),owned.currentStep()==com.whatif.simulation.domain.simulation.SimulationStep.SAVE_RESULT?"SAVE_RESULT":"PREDICT",
                new AiJson().errorJson(code,owned.requestId()),owned.simulationId(),owned.version())==1;
    }
}
