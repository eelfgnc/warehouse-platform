package com.wfp.seller.seller;

import com.wfp.seller.common.util.Ids;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Local development only: the seller of the sample user {@code seller@example.test}. The realm export already gives
 * that user the role and the {@code seller_id}, so nothing is synchronized. The IDs are those of infra/README.md.
 */
@Component
@Profile("dev")
class DevSeed implements ApplicationRunner {

    static final UUID SELLER = UUID.fromString("00000000-0000-7000-8000-000000000001");
    static final UUID SELLER_USER = UUID.fromString("00000000-0000-7000-8000-000000000201");
    static final UUID ADMIN_USER = UUID.fromString("00000000-0000-7000-8000-000000000202");

    private static final Logger log = LoggerFactory.getLogger(DevSeed.class);

    private final JdbcClient jdbc;

    DevSeed(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        // the unique index on approved applications decides, also if two instances start together
        int created = jdbc.sql("""
                WITH application AS (
                    INSERT INTO seller_application (id, applicant_user_id, applicant_email, company_name, contact_name,
                        phone, address_line1, address_city, address_postal_code, address_country, status,
                        decided_by_user_id, decided_at)
                    VALUES (:application, :user, 'seller@example.test', 'Sample Seller', 'Sample Seller',
                        '+4930123456', 'Sample Street 1', 'Berlin', '10115', 'DE', 'APPROVED', :admin, now())
                    ON CONFLICT DO NOTHING
                    RETURNING *)
                INSERT INTO seller (id, application_id, keycloak_user_id, company_name, contact_name, phone,
                    address_line1, address_city, address_postal_code, address_country, provisioning_status,
                    provisioning_synced_at, created_by, updated_by)
                SELECT :seller, id, applicant_user_id, company_name, contact_name, phone, address_line1, address_city,
                    address_postal_code, address_country, 'SYNCED', now(), :admin, :admin
                FROM application""")
                .param("application", Ids.newId()).param("user", SELLER_USER).param("admin", ADMIN_USER)
                .param("seller", SELLER).update();
        if (created > 0) {
            log.info("Created the sample seller {}", SELLER);
        }
    }
}
