package org.lambdaql.spring.jta;

import com.atomikos.jdbc.AtomikosDataSourceBean;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.datasource.LazyConnectionDataSourceProxy;

import javax.sql.DataSource;
import java.util.Properties;

/**
 * The JTA test application (Spring Boot 4, Atomikos starter, MariaDB XA).
 * <p>
 * The Atomikos starter auto-configuration gives the {@code JtaTransactionManager}, and the XA data source is wrapped
 * in a {@link LazyConnectionDataSourceProxy}. There is only one data source; no routing is set up.
 * <p>
 * The database is the local MariaDB verification schema. The values can be changed with the environment variables
 * {@code LQL_MARIADB_URL}, {@code LQL_MARIADB_USER} and {@code LQL_DB_PASSWORD}; the defaults are the same as in
 * {@code lql-db-mariadb.yaml} of the other tests. The password is never written to a file.
 */
@SpringBootApplication
public class JtaTestApplication {

    /**
     * The XA data source of Atomikos on the MariaDB XA driver.
     *
     * @return the pooled XA data source
     */
    @Bean(initMethod = "init", destroyMethod = "close")
    public AtomikosDataSourceBean xaDataSource() {
        AtomikosDataSourceBean xa = new AtomikosDataSourceBean();
        xa.setUniqueResourceName("lqlJtaXa");
        xa.setXaDataSourceClassName("org.mariadb.jdbc.MariaDbDataSource");
        Properties p = new Properties();
        p.setProperty("url", env("LQL_MARIADB_URL", "jdbc:mariadb://localhost:3306/lql_verify"));
        p.setProperty("user", env("LQL_MARIADB_USER", "root"));
        p.setProperty("password", env("LQL_DB_PASSWORD", ""));
        xa.setXaProperties(p);
        xa.setMinPoolSize(1);
        xa.setMaxPoolSize(5);
        return xa;
    }

    /**
     * The data source of the application: the XA data source behind a lazy connection proxy.
     *
     * @param xaDataSource the XA data source
     * @return the data source that Hibernate uses
     */
    @Bean
    @Primary
    public DataSource dataSource(AtomikosDataSourceBean xaDataSource) {
        return new LazyConnectionDataSourceProxy(xaDataSource);
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isEmpty() ? fallback : value;
    }
}
