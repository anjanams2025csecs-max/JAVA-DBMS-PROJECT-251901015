CREATE DATABASE IF NOT EXISTS securebank_db;
USE securebank_db;

CREATE TABLE IF NOT EXISTS customers (
 customer_id BIGINT PRIMARY KEY AUTO_INCREMENT,
 full_name VARCHAR(100) NOT NULL,
 phone VARCHAR(20), email VARCHAR(120) UNIQUE,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS accounts (
 account_no BIGINT PRIMARY KEY, customer_id BIGINT NOT NULL,
 account_type ENUM('SAVINGS','CURRENT') NOT NULL,
 balance DECIMAL(15,2) NOT NULL, pin_hash CHAR(64) NOT NULL,
 failed_pin_attempts INT NOT NULL DEFAULT 0,
 is_locked BOOLEAN NOT NULL DEFAULT FALSE,
 is_frozen BOOLEAN NOT NULL DEFAULT FALSE,
 freeze_reason VARCHAR(255),
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY(customer_id) REFERENCES customers(customer_id),
 CHECK(balance >= -5000.00)
);

CREATE TABLE IF NOT EXISTS audit_log (
 audit_id BIGINT PRIMARY KEY AUTO_INCREMENT, account_no BIGINT NOT NULL,
 action_text VARCHAR(100) NOT NULL, old_balance DECIMAL(15,2), new_balance DECIMAL(15,2),
 details VARCHAR(255), created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY(account_no) REFERENCES accounts(account_no)
);

-- Upgrade older SecureBank databases safely (the checks prevent duplicate-column errors).
DROP PROCEDURE IF EXISTS upgrade_securebank;
DELIMITER //
CREATE PROCEDURE upgrade_securebank()
BEGIN
 IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='accounts' AND column_name='is_frozen') THEN
  ALTER TABLE accounts ADD COLUMN is_frozen BOOLEAN NOT NULL DEFAULT FALSE;
 END IF;
 IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='accounts' AND column_name='freeze_reason') THEN
  ALTER TABLE accounts ADD COLUMN freeze_reason VARCHAR(255);
 END IF;
 IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='accounts' AND column_name='failed_pin_attempts') THEN
  ALTER TABLE accounts ADD COLUMN failed_pin_attempts INT NOT NULL DEFAULT 0;
 END IF;
 IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='accounts' AND column_name='is_locked') THEN
  ALTER TABLE accounts ADD COLUMN is_locked BOOLEAN NOT NULL DEFAULT FALSE;
 END IF;
 IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='audit_log' AND column_name='details') THEN
  ALTER TABLE audit_log ADD COLUMN details VARCHAR(255);
 END IF;
 IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='audit_log' AND column_name='created_at') THEN
  ALTER TABLE audit_log ADD COLUMN created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP;
 END IF;
END//
DELIMITER ;
CALL upgrade_securebank();
DROP PROCEDURE upgrade_securebank;

CREATE TABLE IF NOT EXISTS bank_transactions (
 transaction_id BIGINT PRIMARY KEY AUTO_INCREMENT, account_no BIGINT NOT NULL,
 transaction_type VARCHAR(30) NOT NULL, amount DECIMAL(15,2) NOT NULL,
 balance_after DECIMAL(15,2) NOT NULL, description VARCHAR(255),
 transaction_time TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY(account_no) REFERENCES accounts(account_no), CHECK(amount > 0)
);

CREATE TABLE IF NOT EXISTS audit_log (
 audit_id BIGINT PRIMARY KEY AUTO_INCREMENT, account_no BIGINT NOT NULL,
 action_text VARCHAR(100) NOT NULL, old_balance DECIMAL(15,2), new_balance DECIMAL(15,2),
 details VARCHAR(255), created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY(account_no) REFERENCES accounts(account_no)
);

CREATE TABLE IF NOT EXISTS staff (
 staff_id BIGINT PRIMARY KEY AUTO_INCREMENT,
 full_name VARCHAR(100) NOT NULL,
 username VARCHAR(50) NOT NULL UNIQUE,
 password_hash CHAR(64) NOT NULL,
 role ENUM('ADMIN','MANAGER','STAFF') NOT NULL DEFAULT 'STAFF',
 active BOOLEAN NOT NULL DEFAULT TRUE,
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS fraud_alerts (
 alert_id BIGINT PRIMARY KEY AUTO_INCREMENT,
 account_no BIGINT NOT NULL,
 transaction_amount DECIMAL(15,2) NOT NULL,
 reason VARCHAR(255) NOT NULL,
 status ENUM('PENDING','RESOLVED','CONFIRMED') NOT NULL DEFAULT 'PENDING',
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 reviewed_at TIMESTAMP NULL,
 FOREIGN KEY(account_no) REFERENCES accounts(account_no)
);

CREATE TABLE IF NOT EXISTS savings_goals (
 goal_id BIGINT PRIMARY KEY AUTO_INCREMENT,
 account_no BIGINT NOT NULL,
 goal_name VARCHAR(100) NOT NULL,
 target_amount DECIMAL(15,2) NOT NULL,
 saved_amount DECIMAL(15,2) NOT NULL DEFAULT 0,
 status ENUM('ACTIVE','COMPLETED') NOT NULL DEFAULT 'ACTIVE',
 created_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY(account_no) REFERENCES accounts(account_no),
 CHECK(target_amount > 0), CHECK(saved_amount >= 0)
);

CREATE TABLE IF NOT EXISTS goal_contributions (
 contribution_id BIGINT PRIMARY KEY AUTO_INCREMENT,
 goal_id BIGINT NOT NULL, account_no BIGINT NOT NULL,
 amount DECIMAL(15,2) NOT NULL,
 contributed_at TIMESTAMP DEFAULT CURRENT_TIMESTAMP,
 FOREIGN KEY(goal_id) REFERENCES savings_goals(goal_id),
 FOREIGN KEY(account_no) REFERENCES accounts(account_no),
 CHECK(amount > 0)
);

-- Keep the audit trigger for balance changes.
DROP TRIGGER IF EXISTS trg_accounts_balance_audit;
DELIMITER //
CREATE TRIGGER trg_accounts_balance_audit AFTER UPDATE ON accounts FOR EACH ROW
BEGIN
 IF OLD.balance <> NEW.balance THEN
  INSERT INTO audit_log(account_no,action_text,old_balance,new_balance,details)
  VALUES(NEW.account_no,'BALANCE_UPDATED',OLD.balance,NEW.balance,'Balance changed by a banking operation');
 END IF;
END//
DELIMITER ;

INSERT INTO customers(customer_id,full_name,phone,email) VALUES
(1,'Demo Savings Customer','9000000001','savings.demo@example.com'),
(2,'Demo Current Customer','9000000002','current.demo@example.com')
ON DUPLICATE KEY UPDATE full_name=VALUES(full_name);

INSERT INTO accounts(account_no,customer_id,account_type,balance,pin_hash) VALUES
(1001,1,'SAVINGS',10000.00,SHA2('1234',256)),
(2001,2,'CURRENT',2000.00,SHA2('1234',256)),
(3001,1,'SAVINGS',5000.00,SHA2('1234',256)),
(4001,2,'CURRENT',1500.00,SHA2('1234',256))
ON DUPLICATE KEY UPDATE account_no=account_no;


INSERT INTO bank_transactions(account_no,transaction_type,amount,balance_after,description)
SELECT 1001,'OPENING',10000,10000,'Demo opening balance'
WHERE NOT EXISTS(SELECT 1 FROM bank_transactions WHERE account_no=1001 AND transaction_type='OPENING');
INSERT INTO bank_transactions(account_no,transaction_type,amount,balance_after,description)
SELECT 2001,'OPENING',2000,2000,'Demo opening balance'
WHERE NOT EXISTS(SELECT 1 FROM bank_transactions WHERE account_no=2001 AND transaction_type='OPENING');

INSERT INTO staff(full_name,username,password_hash,role)
VALUES('SecureBank Administrator','admin',SHA2('admin123',256),'ADMIN')
ON DUPLICATE KEY UPDATE username=VALUES(username);
