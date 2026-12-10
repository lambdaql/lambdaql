package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import org.lambdaql.i18n.LqlMessage;

import java.util.ArrayList;
import java.util.List;

/**
 * Test helper: a {@link TxControl} that runs a resource-local transaction on one {@link EntityManager} and records
 * every call in order. Flags make a call fail, to test what the handle does then.
 */
// @start region="control"
final class RecordingTxControl implements TxControl {

    private final EntityManager em;
    private final List<String> calls = new ArrayList<>();

    /** When true, {@link #checkThread()} fails like a handle used on another thread ({@code LQL-4060}). */
    boolean wrongThread;

    /** When not null, {@link #commit()} rolls back and throws this. */
    RuntimeException commitFailure;

    /** When not null, {@link #rollback()} rolls back and then throws this. */
    RuntimeException rollbackFailure;

    /** True after {@link #endByItself()}. */
    private boolean ended;

    /**
     * Starts a transaction on the entity manager.
     *
     * @param em a new entity manager; {@link #release()} closes it
     */
    RecordingTxControl(EntityManager em) {
        this.em = em;
        em.getTransaction().begin();
    }

    @Override
    public void commit() {
        calls.add("commit");
        if (commitFailure != null) {
            em.getTransaction().rollback();
            throw commitFailure;
        }
        em.getTransaction().commit();
    }

    @Override
    public void rollback() {
        calls.add("rollback");
        em.getTransaction().rollback();
        if (rollbackFailure != null) throw rollbackFailure;
    }

    @Override
    public void release() {
        calls.add("release");
        if (!em.isOpen()) return;                   // already cleaned up
        if (em.getTransaction().isActive()) em.getTransaction().rollback();
        em.close();
    }

    @Override
    public boolean ended() {
        return ended;
    }

    /** Rolls back without a call from the handle, as the Spring mode does for handles closed out of order. */
    void endByItself() {
        calls.add("rollback");
        em.getTransaction().rollback();
        ended = true;
    }

    @Override
    public void checkThread() {
        calls.add("checkThread");
        if (wrongThread) throw new IllegalStateException(LqlMessage.TX_WRONG_THREAD.format());
    }

    /**
     * Returns the entity manager of the transaction.
     *
     * @return the entity manager given to the constructor
     */
    EntityManager entityManager() {
        return em;
    }

    /**
     * Returns every call so far, in order.
     *
     * @return the call names ({@code commit}, {@code rollback}, {@code release}, {@code checkThread})
     */
    List<String> calls() {
        return List.copyOf(calls);
    }

    /**
     * Returns the calls that end or clean up the transaction, without {@code checkThread}.
     *
     * @return the call names ({@code commit}, {@code rollback}, {@code release})
     */
    List<String> ends() {
        return calls.stream().filter(c -> !c.equals("checkThread")).toList();
    }
}
// @end
