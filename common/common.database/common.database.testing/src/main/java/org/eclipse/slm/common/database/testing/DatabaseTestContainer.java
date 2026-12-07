package org.eclipse.slm.common.database.testing;

import org.testcontainers.mariadb.MariaDBContainer;

public class DatabaseTestContainer extends MariaDBContainer {

    private static final String DOCKER_IMAGE_NAME = "mariadb:11.8";

    public DatabaseTestContainer() {
        super(DatabaseTestContainer.DOCKER_IMAGE_NAME);
    }
}
