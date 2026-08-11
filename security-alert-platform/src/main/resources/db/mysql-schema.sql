CREATE DATABASE IF NOT EXISTS sec_alert DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
USE sec_alert;

CREATE TABLE IF NOT EXISTS sec_sys_user (
    id BIGINT PRIMARY KEY,
    username VARCHAR(50) NOT NULL UNIQUE,
    password VARCHAR(100) NOT NULL,
    real_name VARCHAR(50),
    email VARCHAR(100),
    phone VARCHAR(30),
    status TINYINT NOT NULL DEFAULT 1,
    create_time DATETIME NOT NULL,
    update_time DATETIME NOT NULL,
    deleted TINYINT NOT NULL DEFAULT 0
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS sec_sys_role (
    id BIGINT PRIMARY KEY,
    role_name VARCHAR(50) NOT NULL,
    role_code VARCHAR(50) NOT NULL UNIQUE,
    description VARCHAR(255),
    status TINYINT NOT NULL DEFAULT 1,
    create_time DATETIME NOT NULL,
    update_time DATETIME NOT NULL,
    deleted TINYINT NOT NULL DEFAULT 0
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS sec_sys_user_role (
    id BIGINT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    role_id BIGINT NOT NULL,
    create_time DATETIME NOT NULL,
    update_time DATETIME NOT NULL,
    deleted TINYINT NOT NULL DEFAULT 0,
    UNIQUE KEY uk_user_role (user_id, role_id)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS sec_system_policy (
    id BIGINT PRIMARY KEY,
    password_length INT NOT NULL,
    login_attempts INT NOT NULL,
    session_timeout INT NOT NULL,
    strong_password TINYINT NOT NULL,
    audit_enabled TINYINT NOT NULL
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS sec_resource_application (
    id BIGINT PRIMARY KEY,
    app_name VARCHAR(100) NOT NULL,
    app_code VARCHAR(100) NOT NULL UNIQUE,
    vendor VARCHAR(100),
    product_type VARCHAR(50),
    base_url VARCHAR(500),
    description VARCHAR(1000),
    status TINYINT NOT NULL DEFAULT 1,
    create_time DATETIME NOT NULL,
    update_time DATETIME NOT NULL,
    deleted TINYINT NOT NULL DEFAULT 0
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS sec_api_interface (
    id BIGINT PRIMARY KEY,
    application_id BIGINT,
    api_name VARCHAR(100) NOT NULL,
    api_code VARCHAR(100) NOT NULL UNIQUE,
    product_type VARCHAR(50) NOT NULL,
    vendor VARCHAR(50) NOT NULL,
    request_method VARCHAR(10) NOT NULL,
    request_url VARCHAR(500) NOT NULL,
    auth_type VARCHAR(30) NOT NULL,
    auth_config TEXT,
    request_params TEXT,
    response_mapping TEXT,
    rate_limit INT NOT NULL DEFAULT 10,
    timeout INT NOT NULL DEFAULT 5000,
    status TINYINT NOT NULL DEFAULT 1,
    create_time DATETIME NOT NULL,
    update_time DATETIME NOT NULL,
    deleted TINYINT NOT NULL DEFAULT 0
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS sec_api_call_log (
    id BIGINT PRIMARY KEY,
    api_id BIGINT NOT NULL,
    call_type VARCHAR(30) NOT NULL,
    request_param TEXT,
    trace_json TEXT,
    response_status INT NOT NULL,
    cost_time INT NOT NULL,
    error_msg VARCHAR(500),
    operator VARCHAR(50),
    call_time DATETIME NOT NULL,
    create_time DATETIME NOT NULL,
    update_time DATETIME NOT NULL,
    deleted TINYINT NOT NULL DEFAULT 0,
    KEY idx_api_time (api_id, call_time)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS sec_api_environment (
    id BIGINT PRIMARY KEY,
    application_id BIGINT NOT NULL,
    environment_name VARCHAR(100) NOT NULL,
    environment_code VARCHAR(100) NOT NULL,
    base_url VARCHAR(500),
    variables TEXT,
    default_environment TINYINT NOT NULL DEFAULT 0,
    status TINYINT NOT NULL DEFAULT 1,
    create_time DATETIME NOT NULL,
    update_time DATETIME NOT NULL,
    deleted TINYINT NOT NULL DEFAULT 0,
    UNIQUE KEY uk_api_environment (application_id, environment_code)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS sec_api_test_scenario (
    id BIGINT PRIMARY KEY,
    scenario_name VARCHAR(150) NOT NULL,
    description VARCHAR(1000),
    application_id BIGINT,
    environment_id BIGINT,
    steps_json LONGTEXT NOT NULL,
    status TINYINT NOT NULL DEFAULT 1,
    last_run_status VARCHAR(20),
    last_run_time DATETIME,
    create_time DATETIME NOT NULL,
    update_time DATETIME NOT NULL,
    deleted TINYINT NOT NULL DEFAULT 0,
    KEY idx_test_scenario_update (update_time)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS sec_api_test_run (
    id BIGINT PRIMARY KEY,
    scenario_id BIGINT NOT NULL,
    scenario_name VARCHAR(150) NOT NULL,
    run_status VARCHAR(20) NOT NULL,
    progress INT NOT NULL DEFAULT 0,
    current_step INT NOT NULL DEFAULT 0,
    total_steps INT NOT NULL DEFAULT 0,
    passed_steps INT NOT NULL DEFAULT 0,
    failed_steps INT NOT NULL DEFAULT 0,
    duration_ms BIGINT NOT NULL DEFAULT 0,
    report_json LONGTEXT,
    operator VARCHAR(100),
    start_time DATETIME NOT NULL,
    end_time DATETIME,
    create_time DATETIME NOT NULL,
    update_time DATETIME NOT NULL,
    deleted TINYINT NOT NULL DEFAULT 0,
    KEY idx_test_run_scenario_time (scenario_id, start_time),
    KEY idx_test_run_status (run_status)
) ENGINE=InnoDB;

CREATE TABLE IF NOT EXISTS sec_generated_skill (
    id BIGINT PRIMARY KEY,
    skill_name VARCHAR(150) NOT NULL,
    description VARCHAR(1000),
    source_type VARCHAR(30) NOT NULL,
    source_id BIGINT NOT NULL,
    protocol VARCHAR(20) NOT NULL,
    files_json LONGTEXT NOT NULL,
    environment_variables_json LONGTEXT NOT NULL,
    operator VARCHAR(100),
    create_time DATETIME NOT NULL,
    update_time DATETIME NOT NULL,
    deleted TINYINT NOT NULL DEFAULT 0,
    UNIQUE KEY uk_generated_skill_source (source_type, source_id),
    KEY idx_generated_skill_name (skill_name)
) ENGINE=InnoDB;
