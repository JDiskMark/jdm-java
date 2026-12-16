package org.metricus.jdm.model;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.Persistence;

/**
 * Access class for the entity manager static reference
 * @author James
 */
public class EM {

    private static EntityManagerFactory emf = null;
    private static EntityManager em = null;

    private static synchronized EntityManagerFactory factory() {
        if (emf == null) {
            emf = Persistence.createEntityManagerFactory("JDiskMarkPU");
        }
        return emf;
    }

    public static synchronized EntityManager getEntityManager() {
        if (em == null) {
            em = factory().createEntityManager();
        }
        return em;
    }

    /**
     * A new EntityManager for a short unit of work confined to one thread, so it
     * cannot interfere with transactions on the shared instance. Caller closes it.
     */
    public static EntityManager createEntityManager() {
        return factory().createEntityManager();
    }
}
