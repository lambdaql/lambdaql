package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;

/**
 * Test helper: a {@link QueryBuilder} that opens transaction handles with a {@link TxControl} given by the test,
 * the way an integration module (for example the Spring module) does.
 */
// @start region="new-transaction"
class ControlledQueryBuilder extends QueryBuilder {

    ControlledQueryBuilder(EntityManagerFactory emf) {
        super(emf);
    }

    /**
     * Opens a handle on the entity manager of the control.
     *
     * @param em      the entity manager whose transaction the control runs
     * @param control ends and cleans up the transaction
     * @param options the transaction options
     * @return the handle
     */
    TxQueryBuilder open(EntityManager em, TxControl control, TxOptions options) {
        return newTransaction(em, control, options);
    }
}
// @end
