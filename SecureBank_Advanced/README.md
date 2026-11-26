# SecureBank — Advanced Java + MySQL Console Banking Project

A console-only (no GUI) Java 17 + Maven + MySQL college project. This upgrade preserves the original banking assignment and adds fraud alerts, savings goals, emergency account freeze, transaction analytics, and a staff admin panel.

## Features

### Existing banking features
- Savings and Current accounts using inheritance and overridden withdrawal methods.
- Savings minimum balance: Rs.1,000.
- Current account overdraft limit: Rs.5,000.
- Deposit, withdraw, transfer, account opening and balance/statement display.
- Custom `InsufficientFundsException`.
- PIN lock after 3 incorrect attempts.
- 4% simple yearly Savings interest (manual demo menu option).
- Last five transactions per account.
- MySQL persistence, JDBC `PreparedStatement`, transaction commit/rollback, and audit trigger.

### Added advanced features
1. **Fraud detection:** flags individual transactions of Rs.50,000 or more and unusually frequent activity (3+ transactions in two minutes). Alerts are recorded as `PENDING` for staff review. This educational rule-based detector is not a real banking fraud model.
2. **Savings goal tracker:** create goals, view target/saved/progress, and contribute money from an account. Goal contribution and account debit happen in one database transaction.
3. **Emergency account freeze:** customer can freeze their own account after PIN verification. Frozen accounts cannot deposit, withdraw, or send/receive transfers until staff unfreezes them.
4. **Transaction analytics:** staff can view account count, total/average balances, transaction counts and totals by type, pending fraud alerts, and frozen-account count.
5. **Staff admin panel:** staff login, account listing (including customers without a linked account), freeze/unfreeze, PIN unlock, fraud alert review, analytics, and audit log.

## Requirements
- JDK 17 or newer
- Apache Maven 3.8+
- MySQL Server 8.0+
- MySQL Workbench (recommended for running the SQL script)
- VS Code with Extension Pack for Java (recommended)

## 1. Extract and open the project
1. Extract `SecureBank_Advanced.zip`.
2. In VS Code choose **File → Open Folder**.
3. Select the extracted `SecureBank_Advanced` folder — the folder that directly contains `pom.xml`.
4. Do not open its parent folder or the `src` folder.

## 2. Check Java and Maven
Open **Terminal → New Terminal** in VS Code and run:

```powershell
java -version
mvn -version
```

Both commands should work. If `mvn` is not recognized, install Maven and add its `bin` folder to Windows PATH. If Java is not found, install JDK 17 and set `JAVA_HOME` to the JDK installation folder.

## 3. Create / upgrade the MySQL database
1. Start MySQL Server.
2. Open MySQL Workbench and connect to your local server.
3. Choose **File → Open SQL Script** and open `database/schema.sql`.
4. Click the lightning icon to execute the complete script.
5. The script creates `securebank_db`, required tables, a balance-audit trigger, four demo accounts and a demo staff login. It also adds the new columns to the earlier SecureBank schema if they are missing. Re-running it adds missing demo accounts without resetting existing balances or PIN settings.
6. Refresh the Schemas panel. You should see `securebank_db`.

> The script is designed to be re-runnable. It does not drop your existing database or existing account records. Back up important data before running schema changes.

## 4. Configure the MySQL password
Open:

`src/main/resources/db.properties`

Change:

```properties
db.username=root
db.password=CHANGE_ME
```

to your MySQL username and password, for example:

```properties
db.username=root
db.password=your_actual_mysql_password
```

Do not include quotation marks. Save the file. If your MySQL server uses a different port, update `db.url`.

## 5. Compile and run
In the VS Code terminal, make sure the current directory contains `pom.xml`, then run:

```powershell
mvn clean compile
mvn exec:java
```

Or run both in one command:

```powershell
mvn clean compile exec:java
```

The first Maven run may take a little longer while it downloads the MySQL JDBC driver.

## Demo login details

| Purpose | Account / username | PIN / password |
|---|---:|---:|
| Demo Savings customer | `1001` | `1234` |
| Demo Savings customer | `3001` | `1234` |
| Demo Current customer | `2001` | `1234` |
| Demo Current customer | `4001` | `1234` |
| Staff administrator | `admin` | `admin123` |

Demo opening balances: Savings Rs.10,000; Current Rs.2,000.

## Suggested demo flow
1. Choose **Customer banking** and open account `1001` with PIN `1234`.
2. Check balance and view the last five transactions.
3. Create a savings goal (for example, `Laptop`, target Rs.30,000).
4. Contribute an amount to the goal and view progress.
5. Make a transaction of Rs.50,000 or more on a suitable test account to create a fraud alert. (Savings account withdrawal rules still apply.)
6. Return to the main menu, log in as staff (`admin` / `admin123`), and review the fraud alert.
7. Freeze an account from the customer menu, then try a transaction; staff can unfreeze it.
8. Open staff analytics and audit log.

## Important implementation notes
- All money values use `BigDecimal`, not floating-point types.
- SQL uses `PreparedStatement`.
- Transfers and savings-goal contributions use JDBC transactions with rollback on failure.
- Account balance changes are also recorded by a MySQL trigger in `audit_log`.
- PINs and staff passwords are SHA-256 hashed for this classroom demonstration. SHA-256 alone is not an appropriate password-storage scheme for a production bank; production systems should use a salted, slow password hash and stronger authentication.
- The fraud rules are simple demonstration rules. They flag transactions for staff review; they do not automatically block or reverse a transaction.
- The 4% interest option is a manual simple-interest demonstration and should not be treated as a real bank interest calculation.
- This project is for learning and demonstration, not production banking.

## Troubleshooting

**`The goal of this project could not be built because there is no POM in this directory`**
- Run `pwd` / `Get-Location` and `dir`.
- `pom.xml` must appear in the current directory.
- Use `cd "path\to\SecureBank_Advanced"` before Maven commands.

**`Access denied for user 'root'`**
- Check `db.username` and `db.password` in `db.properties`.

**`Unknown database 'securebank_db'`**
- Run `database/schema.sql` in MySQL Workbench.

**`Communications link failure`**
- Ensure MySQL Server is running and the port in `db.url` is correct.

**`Table ... doesn't exist` or missing-column error**
- Execute the full `database/schema.sql` script again, and check that the active schema is `securebank_db`.

**Maven compiler errors**
- Check `java -version` and `mvn -version`; use JDK 17 or newer.
