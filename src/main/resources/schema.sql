CREATE TABLE IF NOT EXISTS app_account (
  code VARCHAR(40) PRIMARY KEY, name VARCHAR(80) NOT NULL, role VARCHAR(20) NOT NULL, password_hash VARCHAR(100) NOT NULL
);
CREATE TABLE IF NOT EXISTS account_security (
  code VARCHAR(40) PRIMARY KEY,
  revision BIGINT NOT NULL DEFAULT 1,
  must_change BOOLEAN NOT NULL,
  failures INT NOT NULL DEFAULT 0,
  locked_until BIGINT NOT NULL DEFAULT 0,
  FOREIGN KEY (code) REFERENCES app_account(code)
);
CREATE TABLE IF NOT EXISTS station (
  code VARCHAR(40) PRIMARY KEY, name VARCHAR(80) NOT NULL
);
CREATE TABLE IF NOT EXISTS fixture_model (
  code VARCHAR(40) PRIMARY KEY, name VARCHAR(80) NOT NULL
);
CREATE TABLE IF NOT EXISTS model_station (
  model VARCHAR(40) NOT NULL, station VARCHAR(40) NOT NULL,
  PRIMARY KEY (model, station),
  FOREIGN KEY (model) REFERENCES fixture_model(code),
  FOREIGN KEY (station) REFERENCES station(code)
);
CREATE TABLE IF NOT EXISTS work_order (
  code VARCHAR(40) PRIMARY KEY, station VARCHAR(40) NOT NULL,
  operator VARCHAR(40) NOT NULL, status VARCHAR(20) NOT NULL,
  created TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  FOREIGN KEY (station) REFERENCES station(code),
  FOREIGN KEY (operator) REFERENCES app_account(code)
);
CREATE TABLE IF NOT EXISTS demand (
  order_code VARCHAR(40) NOT NULL, model VARCHAR(40) NOT NULL,
  quantity INT NOT NULL, PRIMARY KEY (order_code, model),
  FOREIGN KEY (order_code) REFERENCES work_order(code),
  FOREIGN KEY (model) REFERENCES fixture_model(code)
);
CREATE TABLE IF NOT EXISTS fixture (
  code VARCHAR(40) PRIMARY KEY, model VARCHAR(40) NOT NULL,
  location VARCHAR(80) NOT NULL, state VARCHAR(20) NOT NULL, order_code VARCHAR(40),
  FOREIGN KEY (model) REFERENCES fixture_model(code),
  FOREIGN KEY (order_code) REFERENCES work_order(code)
);
CREATE TABLE IF NOT EXISTS fixture_station (
  fixture VARCHAR(40) NOT NULL, station VARCHAR(40) NOT NULL,
  PRIMARY KEY (fixture, station),
  FOREIGN KEY (fixture) REFERENCES fixture(code),
  FOREIGN KEY (station) REFERENCES station(code)
);
CREATE TABLE IF NOT EXISTS fixture_event (
  id BIGINT AUTO_INCREMENT PRIMARY KEY, fixture VARCHAR(40) NOT NULL, from_state VARCHAR(20),
  to_state VARCHAR(20) NOT NULL, actor VARCHAR(40) NOT NULL, action_name VARCHAR(40) NOT NULL,
  order_code VARCHAR(40), note VARCHAR(160) NOT NULL,
  happened TIMESTAMP(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
  FOREIGN KEY (fixture) REFERENCES fixture(code),
  FOREIGN KEY (actor) REFERENCES app_account(code),
  FOREIGN KEY (order_code) REFERENCES work_order(code)
);
