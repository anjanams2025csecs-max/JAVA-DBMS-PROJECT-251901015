package com.securebank;

import java.io.InputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;

public class BankApp {
    private static final BigDecimal SAVINGS_MIN = new BigDecimal("1000.00");
    private static final BigDecimal OVERDRAFT = new BigDecimal("5000.00");
    private static final BigDecimal FRAUD_LIMIT = new BigDecimal("50000.00");
    private static final Scanner IN = new Scanner(System.in);
    private static final Properties CONFIG = new Properties();

    public static void main(String[] args) {
        try (InputStream in = BankApp.class.getClassLoader().getResourceAsStream("db.properties")) {
            if (in == null) throw new IllegalStateException("db.properties is missing.");
            CONFIG.load(in);
            try (Connection ignored = connect()) {
                System.out.println("Connected to SecureBank MySQL database.");
            }
        } catch (Exception e) {
            System.out.println("Database connection failed: " + e.getMessage());
            System.out.println("Run database/schema.sql and check src/main/resources/db.properties.");
            return;
        }
        while (true) {
            System.out.println("""

                    ============ SECUREBANK ============
                    1. Customer banking
                    2. Staff administration
                    3. Exit
                    """);
            int choice = integer("Choose: ");
            try {
                if (choice == 1) customerMenu();
                else if (choice == 2) staffLogin();
                else if (choice == 3) { System.out.println("Thank you for using SecureBank."); return; }
                else System.out.println("Choose 1, 2 or 3.");
            } catch (Exception e) { System.out.println("Operation failed: " + e.getMessage()); }
        }
    }

    private static Connection connect() throws Exception {
        String password = CONFIG.getProperty("db.password", "");
        if (password.equals("CHANGE_ME")) throw new IllegalStateException("Change db.password in db.properties.");
        return DriverManager.getConnection(CONFIG.getProperty("db.url"),
                CONFIG.getProperty("db.username"), password);
    }
    private static String hash(String value) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8)));
    }
    private static String ask(String prompt) { System.out.print(prompt); return IN.nextLine().trim(); }
    private static int integer(String prompt) {
        while (true) try { return Integer.parseInt(ask(prompt)); }
        catch (NumberFormatException e) { System.out.println("Enter a whole number."); }
    }
    private static long accountNumber(String prompt) {
        while (true) try { return Long.parseLong(ask(prompt)); }
        catch (NumberFormatException e) { System.out.println("Enter a valid account number."); }
    }
    private static BigDecimal money(String prompt) {
        while (true) try {
            BigDecimal n = new BigDecimal(ask(prompt));
            if (n.scale() > 2) { System.out.println("Use at most 2 decimal places."); continue; }
            return n;
        } catch (NumberFormatException e) { System.out.println("Enter an amount like 1500 or 1500.50."); }
    }

    private static void customerMenu() throws Exception {
        while (true) {
            System.out.println("""

                    -------- CUSTOMER MENU --------
                    1. Open account
                    2. Deposit
                    3. Withdraw
                    4. Transfer
                    5. Check balance / last 5 transactions
                    6. Create savings goal
                    7. View savings goals
                    8. Contribute to savings goal
                    9. Freeze my account (emergency)
                    10. Apply yearly Savings interest (4%)
                    11. Exit customer menu
                    """);
            int c = integer("Choose: ");
            try {
                switch (c) {
                    case 1 -> openAccount();
                    case 2 -> deposit();
                    case 3 -> withdraw();
                    case 4 -> transfer();
                    case 5 -> statement();
                    case 6 -> createGoal();
                    case 7 -> viewGoals();
                    case 8 -> contributeGoal();
                    case 9 -> freezeOwnAccount();
                    case 10 -> applyInterest();
                    case 11 -> { return; }
                    default -> System.out.println("Choose 1 to 11.");
                }
            } catch (Exception e) { System.out.println("Operation failed: " + e.getMessage()); }
        }
    }

    private static void openAccount() throws Exception {
        String name = ask("Customer name: "), phone = ask("Phone (optional): "), email = ask("Email (optional): ");
        long no = accountNumber("Choose unique account number: ");
        String type;
        do { type = ask("Type (SAVINGS/CURRENT): ").toUpperCase(Locale.ROOT); }
        while (!type.equals("SAVINGS") && !type.equals("CURRENT"));
        BigDecimal opening = money("Opening balance: Rs.");
        String pin = ask("Create 4-digit PIN: ");
        if (name.isBlank() || !pin.matches("\\d{4}") || opening.signum() < 0)
            throw new IllegalArgumentException("Name is required, PIN must be 4 digits and balance cannot be negative.");
        if (type.equals("SAVINGS") && opening.compareTo(SAVINGS_MIN) < 0)
            throw new IllegalArgumentException("Savings opening balance must be at least Rs.1000.");
        try (Connection c = connect()) {
            c.setAutoCommit(false);
            try {
                long customerId;
                try (PreparedStatement p = c.prepareStatement(
                        "INSERT INTO customers(full_name,phone,email) VALUES(?,?,?)", Statement.RETURN_GENERATED_KEYS)) {
                    p.setString(1,name); p.setString(2,phone.isBlank()?null:phone); p.setString(3,email.isBlank()?null:email);
                    p.executeUpdate(); try (ResultSet r=p.getGeneratedKeys()) { r.next(); customerId=r.getLong(1); }
                }
                try (PreparedStatement p = c.prepareStatement(
                        "INSERT INTO accounts(account_no,customer_id,account_type,balance,pin_hash) VALUES(?,?,?,?,?)")) {
                    p.setLong(1,no); p.setLong(2,customerId); p.setString(3,type); p.setBigDecimal(4,opening); p.setString(5,hash(pin)); p.executeUpdate();
                }
                if (opening.signum()>0) addTransaction(c,no,"OPENING",opening,opening,"Account opened");
                audit(c,no,"ACCOUNT_OPENED","New account created");
                c.commit(); System.out.println("Account created successfully. Account number: "+no);
            } catch(Exception e) { c.rollback(); throw e; }
        }
    }

    private static Account findAccount(Connection c, long no, boolean lock) throws Exception {
        String sql = "SELECT a.account_no,a.customer_id,c.full_name,a.account_type,a.balance,a.is_locked,a.is_frozen " +
                "FROM accounts a JOIN customers c ON c.customer_id=a.customer_id WHERE a.account_no=?" +
                (lock ? " FOR UPDATE" : "");
        try (PreparedStatement p=c.prepareStatement(sql)) {
            p.setLong(1,no); try (ResultSet r=p.executeQuery()) {
                if (!r.next()) return null;
                String type=r.getString("account_type");
                if (type.equals("SAVINGS")) return new SavingsAccount(no,r.getLong("customer_id"),r.getString("full_name"),r.getBigDecimal("balance"),r.getBoolean("is_locked"),r.getBoolean("is_frozen"));
                return new CurrentAccount(no,r.getLong("customer_id"),r.getString("full_name"),r.getBigDecimal("balance"),r.getBoolean("is_locked"),r.getBoolean("is_frozen"));
            }
        }
    }

    private static void authenticate(Connection c, long no, String pin) throws Exception {
        try (PreparedStatement p=c.prepareStatement("SELECT pin_hash,failed_pin_attempts,is_locked,is_frozen FROM accounts WHERE account_no=? FOR UPDATE")) {
            p.setLong(1,no); try (ResultSet r=p.executeQuery()) {
                if (!r.next()) throw new IllegalArgumentException("Account not found.");
                if (r.getBoolean("is_locked")) throw new SecurityException("PIN locked. Contact staff to unlock.");
                if (r.getBoolean("is_frozen")) throw new SecurityException("Account is emergency-frozen. Contact staff.");
                if (!MessageDigest.isEqual(r.getString("pin_hash").getBytes(StandardCharsets.UTF_8),
                        hash(pin).getBytes(StandardCharsets.UTF_8))) {
                    int attempts=r.getInt("failed_pin_attempts")+1;
                    try (PreparedStatement u=c.prepareStatement("UPDATE accounts SET failed_pin_attempts=?,is_locked=? WHERE account_no=?")) {
                        u.setInt(1,attempts); u.setBoolean(2,attempts>=3); u.setLong(3,no); u.executeUpdate();
                    }
                    c.commit();
                    throw new SecurityException(attempts>=3 ? "Wrong PIN. Account locked after 3 attempts." :
                            "Wrong PIN. Attempt "+attempts+" of 3.");
                }
            }
        }
        try (PreparedStatement p=c.prepareStatement("UPDATE accounts SET failed_pin_attempts=0 WHERE account_no=?")) {
            p.setLong(1,no); p.executeUpdate();
        }
    }

    private static void addTransaction(Connection c,long no,String type,BigDecimal amount,BigDecimal balance,String desc) throws SQLException {
        try (PreparedStatement p=c.prepareStatement(
                "INSERT INTO bank_transactions(account_no,transaction_type,amount,balance_after,description) VALUES(?,?,?,?,?)")) {
            p.setLong(1,no); p.setString(2,type); p.setBigDecimal(3,amount.abs()); p.setBigDecimal(4,balance); p.setString(5,desc); p.executeUpdate();
        }
    }
    private static void audit(Connection c,long no,String action,String detail) throws SQLException {
        try (PreparedStatement p=c.prepareStatement("INSERT INTO audit_log(account_no,action_text,details) VALUES(?,?,?)")) {
            p.setLong(1,no); p.setString(2,action); p.setString(3,detail); p.executeUpdate();
        }
    }
    private static void saveBalance(Connection c,Account a) throws SQLException {
        try (PreparedStatement p=c.prepareStatement("UPDATE accounts SET balance=? WHERE account_no=?")) {
            p.setBigDecimal(1,a.balance); p.setLong(2,a.number); p.executeUpdate();
        }
    }
    private static void flagFraud(Connection c,long no,BigDecimal amount,String reason) throws SQLException {
        try (PreparedStatement p=c.prepareStatement(
                "INSERT INTO fraud_alerts(account_no,transaction_amount,reason,status) VALUES(?,?,?,'PENDING')")) {
            p.setLong(1,no); p.setBigDecimal(2,amount); p.setString(3,reason); p.executeUpdate();
        }
        audit(c,no,"FRAUD_ALERT",reason);
        System.out.println("SECURITY ALERT: transaction recorded for staff review ("+reason+").");
    }
    private static void checkFraud(Connection c,long no,BigDecimal amount) throws SQLException {
        if (amount.compareTo(FRAUD_LIMIT)>=0) {
            flagFraud(c,no,amount,"Single transaction is Rs.50,000 or more");
            return;
        }
        try (PreparedStatement p=c.prepareStatement(
                "SELECT COUNT(*) FROM bank_transactions WHERE account_no=? AND transaction_time >= NOW() - INTERVAL 2 MINUTE")) {
            p.setLong(1,no); try (ResultSet r=p.executeQuery()) {
                if (r.next() && r.getInt(1)>=3) flagFraud(c,no,amount,"Unusually frequent transactions: 3 or more within 2 minutes");
            }
        }
    }

    private static void deposit() throws Exception {
        long no=accountNumber("Account number: "); String pin=ask("PIN: "); BigDecimal amount=money("Deposit amount: Rs.");
        requirePositive(amount);
        try (Connection c=connect()) { c.setAutoCommit(false); try {
            authenticate(c,no,pin); Account a=findAccount(c,no,true); a.deposit(amount); saveBalance(c,a);
            addTransaction(c,no,"DEPOSIT",amount,a.balance,"Cash deposit"); checkFraud(c,no,amount); c.commit();
            System.out.println("Deposit successful. Balance: Rs."+a.balance);
        } catch(Exception e) { if(!c.getAutoCommit()) c.rollback(); throw e; } }
    }
    private static void withdraw() throws Exception {
        long no=accountNumber("Account number: "); String pin=ask("PIN: "); BigDecimal amount=money("Withdrawal amount: Rs.");
        requirePositive(amount);
        try (Connection c=connect()) { c.setAutoCommit(false); try {
            authenticate(c,no,pin); Account a=findAccount(c,no,true); a.withdraw(amount); saveBalance(c,a);
            addTransaction(c,no,"WITHDRAWAL",amount,a.balance,"Cash withdrawal"); checkFraud(c,no,amount); c.commit();
            System.out.println("Withdrawal successful. Balance: Rs."+a.balance);
        } catch(Exception e) { if(!c.getAutoCommit()) c.rollback(); throw e; } }
    }
    private static void transfer() throws Exception {
        long from=accountNumber("From account: "); String pin=ask("Source PIN: "); long to=accountNumber("To account: ");
        BigDecimal amount=money("Transfer amount: Rs."); requirePositive(amount);
        if(from==to) throw new IllegalArgumentException("Source and destination must differ.");
        try (Connection c=connect()) { c.setAutoCommit(false); try {
            authenticate(c,from,pin);
            long first=Math.min(from,to), second=Math.max(from,to);
            Account a=findAccount(c,first,true), b=findAccount(c,second,true);
            if(a==null||b==null) throw new IllegalArgumentException("Source or destination account not found.");
            Account source=from==first?a:b, destination=to==first?a:b;
            if(destination.frozen || destination.locked) throw new SecurityException("Destination account is frozen or locked.");
            source.withdraw(amount); destination.deposit(amount); saveBalance(c,source); saveBalance(c,destination);
            addTransaction(c,from,"TRANSFER_OUT",amount,source.balance,"Transfer to "+to);
            addTransaction(c,to,"TRANSFER_IN",amount,destination.balance,"Transfer from "+from);
            checkFraud(c,from,amount); c.commit(); System.out.println("Transfer completed.");
        } catch(Exception e) { if(!c.getAutoCommit()) c.rollback(); throw e; } }
    }
    private static void statement() throws Exception {
        long no=accountNumber("Account number: ");
        try(Connection c=connect()) {
            Account a=findAccount(c,no,false); if(a==null) throw new IllegalArgumentException("Account not found.");
            a.display();
            try(PreparedStatement p=c.prepareStatement("SELECT transaction_type,amount,balance_after,description,transaction_time FROM bank_transactions WHERE account_no=? ORDER BY transaction_time DESC,transaction_id DESC LIMIT 5")) {
                p.setLong(1,no); try(ResultSet r=p.executeQuery()) {
                    System.out.println("Last five transactions (newest first):");
                    while(r.next()) System.out.printf("%-14s Rs.%-10s balance Rs.%-10s %-30s %s%n",
                            r.getString(1),r.getBigDecimal(2),r.getBigDecimal(3),r.getString(4),r.getTimestamp(5));
                }
            }
        }
    }
    private static void requirePositive(BigDecimal amount) {
        if(amount==null||amount.signum()<=0) throw new IllegalArgumentException("Amount must be greater than zero.");
    }


    private static void applyInterest() throws Exception {
        long no=accountNumber("Savings account number: "); String pin=ask("PIN: ");
        try(Connection c=connect()) { c.setAutoCommit(false); try {
            authenticate(c,no,pin); Account a=findAccount(c,no,true);
            if(!(a instanceof SavingsAccount savings)) throw new IllegalArgumentException("Interest is only for Savings accounts.");
            BigDecimal interest=savings.interest();
            if(interest.signum()<=0) throw new IllegalArgumentException("No positive balance to earn interest.");
            savings.deposit(interest); saveBalance(c,savings);
            addTransaction(c,no,"INTEREST",interest,savings.balance,"Simple yearly interest at 4%");
            c.commit(); System.out.println("Interest credited: Rs."+interest);
        } catch(Exception e) { if(!c.getAutoCommit()) c.rollback(); throw e; } }
    }

    // Savings goal tracker
    private static void createGoal() throws Exception {
        long no=accountNumber("Account number: "); String pin=ask("PIN: ");
        String title=ask("Goal name (e.g. New laptop): "); BigDecimal target=money("Target amount: Rs.");
        requirePositive(target);
        try(Connection c=connect()) { authenticate(c,no,pin);
            try(PreparedStatement p=c.prepareStatement("INSERT INTO savings_goals(account_no,goal_name,target_amount,saved_amount,status) VALUES(?,?,?,0,'ACTIVE')")) {
                p.setLong(1,no); p.setString(2,title); p.setBigDecimal(3,target); p.executeUpdate();
            }
            System.out.println("Savings goal created.");
        }
    }
    private static void viewGoals() throws Exception {
        long no=accountNumber("Account number: ");
        try(Connection c=connect(); PreparedStatement p=c.prepareStatement(
                "SELECT goal_id,goal_name,target_amount,saved_amount,status FROM savings_goals WHERE account_no=? ORDER BY goal_id")) {
            p.setLong(1,no); try(ResultSet r=p.executeQuery()) {
                System.out.println("ID | Goal | Target | Saved | Progress | Status");
                while(r.next()) {
                    BigDecimal target=r.getBigDecimal(3), saved=r.getBigDecimal(4);
                    BigDecimal percent=saved.multiply(new BigDecimal("100")).divide(target,1,RoundingMode.HALF_UP);
                    System.out.printf("%d | %s | Rs.%s | Rs.%s | %s%% | %s%n",r.getLong(1),r.getString(2),target,saved,percent,r.getString(5));
                }
            }
        }
    }
    private static void contributeGoal() throws Exception {
        long no=accountNumber("Account number: "); String pin=ask("PIN: "); long goal=accountNumber("Goal ID: ");
        BigDecimal amount=money("Contribution amount: Rs."); requirePositive(amount);
        try(Connection c=connect()) { c.setAutoCommit(false); try {
            authenticate(c,no,pin);
            Account a=findAccount(c,no,true); a.withdraw(amount); saveBalance(c,a);
            BigDecimal target,saved;
            try(PreparedStatement p=c.prepareStatement("SELECT target_amount,saved_amount FROM savings_goals WHERE goal_id=? AND account_no=? AND status='ACTIVE' FOR UPDATE")) {
                p.setLong(1,goal); p.setLong(2,no); try(ResultSet r=p.executeQuery()) {
                    if(!r.next()) throw new IllegalArgumentException("Active goal not found for this account.");
                    target=r.getBigDecimal(1); saved=r.getBigDecimal(2);
                }
            }
            BigDecimal newSaved=saved.add(amount);
            try(PreparedStatement p=c.prepareStatement("UPDATE savings_goals SET saved_amount=?,status=? WHERE goal_id=?")) {
                p.setBigDecimal(1,newSaved); p.setString(2,newSaved.compareTo(target)>=0?"COMPLETED":"ACTIVE"); p.setLong(3,goal); p.executeUpdate();
            }
            addTransaction(c,no,"GOAL_SAVE",amount,a.balance,"Contribution to savings goal #"+goal);
            try(PreparedStatement p=c.prepareStatement("INSERT INTO goal_contributions(goal_id,account_no,amount) VALUES(?,?,?)")) {
                p.setLong(1,goal); p.setLong(2,no); p.setBigDecimal(3,amount); p.executeUpdate();
            }
            c.commit(); System.out.println("Goal contribution saved. Total saved: Rs."+newSaved);
        } catch(Exception e) { if(!c.getAutoCommit()) c.rollback(); throw e; } }
    }

    private static void freezeOwnAccount() throws Exception {
        long no=accountNumber("Account number: "); String pin=ask("PIN: "); String reason=ask("Reason for emergency freeze: ");
        try(Connection c=connect()) { c.setAutoCommit(false); try {
            // Authenticate before applying freeze; frozen status is separate from PIN lock.
            try(PreparedStatement p=c.prepareStatement("SELECT pin_hash,is_locked FROM accounts WHERE account_no=? FOR UPDATE")) {
                p.setLong(1,no); try(ResultSet r=p.executeQuery()) {
                    if(!r.next()) throw new IllegalArgumentException("Account not found.");
                    if(r.getBoolean(2)) throw new SecurityException("PIN is locked; contact staff.");
                    if(!MessageDigest.isEqual(r.getString(1).getBytes(StandardCharsets.UTF_8),hash(pin).getBytes(StandardCharsets.UTF_8)))
                        throw new SecurityException("Incorrect PIN.");
                }
            }
            try(PreparedStatement p=c.prepareStatement("UPDATE accounts SET is_frozen=TRUE,freeze_reason=? WHERE account_no=?")) {
                p.setString(1,reason.isBlank()?"Customer requested emergency freeze":reason); p.setLong(2,no); p.executeUpdate();
            }
            audit(c,no,"ACCOUNT_FROZEN",reason); c.commit(); System.out.println("Account frozen. Transactions are disabled until staff unfreezes it.");
        } catch(Exception e) { if(!c.getAutoCommit()) c.rollback(); throw e; } }
    }

    // Staff administration
    private static void staffLogin() throws Exception {
        String username=ask("Staff username: "), password=ask("Staff password: ");
        try(Connection c=connect(); PreparedStatement p=c.prepareStatement("SELECT staff_id,full_name,password_hash FROM staff WHERE username=? AND active=TRUE")) {
            p.setString(1,username); try(ResultSet r=p.executeQuery()) {
                if(!r.next() || !MessageDigest.isEqual(r.getString("password_hash").getBytes(StandardCharsets.UTF_8),
                        hash(password).getBytes(StandardCharsets.UTF_8))) {
                    System.out.println("Invalid staff login."); return;
                }
                System.out.println("Welcome, "+r.getString("full_name")+".");
            }
        }
        staffMenu();
    }
    private static void staffMenu() throws Exception {
        while(true) {
            System.out.println("""

                    -------- STAFF ADMIN PANEL --------
                    1. View all accounts
                    2. Freeze / unfreeze account
                    3. Unlock PIN
                    4. Review fraud alerts
                    5. Transaction analytics
                    6. View audit log
                    7. Exit staff panel
                    """);
            int c=integer("Choose: ");
            try {
                switch(c) {
                    case 1 -> listAccounts();
                    case 2 -> staffFreeze();
                    case 3 -> unlockPin();
                    case 4 -> reviewFraud();
                    case 5 -> analytics();
                    case 6 -> auditReport();
                    case 7 -> { return; }
                    default -> System.out.println("Choose 1 to 7.");
                }
            } catch(Exception e) { System.out.println("Admin action failed: "+e.getMessage()); }
        }
    }
    private static void listAccounts() throws Exception {
        try(Connection c=connect(); PreparedStatement p=c.prepareStatement(
                "SELECT a.account_no,c.full_name,a.account_type,a.balance,a.is_locked,a.is_frozen " +
                "FROM customers c LEFT JOIN accounts a ON a.customer_id=c.customer_id " +
                "ORDER BY c.customer_id,a.account_no");
            ResultSet r=p.executeQuery()) {
            System.out.println("Customer | Account | Type | Balance | PIN locked | Frozen");
            while(r.next()) {
                String accountNo=r.getString("account_no");
                if(accountNo==null) {
                    System.out.printf("%s | No account linked | - | - | - | -%n",r.getString("full_name"));
                } else {
                    System.out.printf("%s | %s | %s | Rs.%s | %s | %s%n",
                            r.getString("full_name"),accountNo,r.getString("account_type"),
                            r.getBigDecimal("balance"),r.getBoolean("is_locked"),r.getBoolean("is_frozen"));
                }
            }
        }
    }
    private static void staffFreeze() throws Exception {
        long no=accountNumber("Account number: "); String action=ask("Type FREEZE or UNFREEZE: ").toUpperCase(Locale.ROOT);
        String reason=ask("Reason: ");
        if(!action.equals("FREEZE")&&!action.equals("UNFREEZE")) throw new IllegalArgumentException("Enter FREEZE or UNFREEZE.");
        try(Connection c=connect()) {
            try(PreparedStatement p=c.prepareStatement("UPDATE accounts SET is_frozen=?,freeze_reason=? WHERE account_no=?")) {
                p.setBoolean(1,action.equals("FREEZE")); p.setString(2,action.equals("FREEZE")?reason:null); p.setLong(3,no);
                if(p.executeUpdate()==0) throw new IllegalArgumentException("Account not found.");
            }
            auditStandalone(no,"STAFF_"+action,reason); System.out.println("Account action completed: "+action+".");
        }
    }
    private static void unlockPin() throws Exception {
        long no=accountNumber("Account number: ");
        try(Connection c=connect(); PreparedStatement p=c.prepareStatement("UPDATE accounts SET is_locked=FALSE,failed_pin_attempts=0 WHERE account_no=?")) {
            p.setLong(1,no); if(p.executeUpdate()==0) throw new IllegalArgumentException("Account not found.");
        }
        auditStandalone(no,"PIN_UNLOCKED","Staff reset failed PIN attempts."); System.out.println("PIN lock cleared.");
    }
    private static void reviewFraud() throws Exception {
        try(Connection c=connect(); PreparedStatement p=c.prepareStatement(
                "SELECT alert_id,account_no,transaction_amount,reason,created_at FROM fraud_alerts WHERE status='PENDING' ORDER BY created_at")) {
            try(ResultSet r=p.executeQuery()) {
                System.out.println("Pending alerts:");
                while(r.next()) System.out.printf("ID %d | Account %d | Rs.%s | %s | %s%n",
                        r.getLong(1),r.getLong(2),r.getBigDecimal(3),r.getString(4),r.getTimestamp(5));
            }
        }
        long id=accountNumber("Alert ID to review (0 to return): "); if(id==0)return;
        String status=ask("Decision (RESOLVED/CONFIRMED): ").toUpperCase(Locale.ROOT);
        if(!status.equals("RESOLVED")&&!status.equals("CONFIRMED")) throw new IllegalArgumentException("Invalid decision.");
        try(Connection c=connect(); PreparedStatement p=c.prepareStatement(
                "UPDATE fraud_alerts SET status=?,reviewed_at=NOW() WHERE alert_id=? AND status='PENDING'")) {
            p.setString(1,status); p.setLong(2,id); if(p.executeUpdate()==0) throw new IllegalArgumentException("Pending alert not found.");
        }
        System.out.println("Fraud alert marked "+status+".");
    }
    private static void analytics() throws Exception {
        try(Connection c=connect()) {
            try(PreparedStatement p=c.prepareStatement("SELECT COUNT(*),COALESCE(SUM(balance),0),COALESCE(AVG(balance),0) FROM accounts"); ResultSet r=p.executeQuery()) {
                r.next(); System.out.printf("Accounts: %d | Total balance: Rs.%s | Average balance: Rs.%s%n",r.getLong(1),r.getBigDecimal(2),r.getBigDecimal(3));
            }
            try(PreparedStatement p=c.prepareStatement("SELECT transaction_type,COUNT(*),COALESCE(SUM(amount),0) FROM bank_transactions GROUP BY transaction_type ORDER BY transaction_type"); ResultSet r=p.executeQuery()) {
                System.out.println("Transaction summary:");
                while(r.next()) System.out.printf("%s | Count: %d | Total: Rs.%s%n",r.getString(1),r.getLong(2),r.getBigDecimal(3));
            }
            try(PreparedStatement p=c.prepareStatement("SELECT COUNT(*) FROM fraud_alerts WHERE status='PENDING'"); ResultSet r=p.executeQuery()) {
                r.next(); System.out.println("Pending fraud alerts: "+r.getInt(1));
            }
            try(PreparedStatement p=c.prepareStatement("SELECT COUNT(*) FROM accounts WHERE is_frozen=TRUE"); ResultSet r=p.executeQuery()) {
                r.next(); System.out.println("Frozen accounts: "+r.getInt(1));
            }
        }
    }
    private static void auditStandalone(long no,String action,String detail) throws Exception {
        try(Connection c=connect()) { audit(c,no,action,detail); }
    }
    private static void auditReport() throws Exception {
        try(Connection c=connect(); PreparedStatement p=c.prepareStatement(
                "SELECT account_no,action_text,details,created_at FROM audit_log ORDER BY audit_id DESC LIMIT 20"); ResultSet r=p.executeQuery()) {
            while(r.next()) System.out.printf("Account %d | %s | %s | %s%n",r.getLong(1),r.getString(2),r.getString(3),r.getTimestamp(4));
        }
    }

    private abstract static class Account {
        final long number, customerId; final String name, type; BigDecimal balance; boolean locked, frozen;
        Account(long n,long id,String name,String type,BigDecimal b,boolean locked,boolean frozen) {
            number=n; customerId=id; this.name=name; this.type=type; balance=b; this.locked=locked; this.frozen=frozen;
        }
        abstract void withdraw(BigDecimal amount) throws InsufficientFundsException;
        void deposit(BigDecimal amount) { requirePositive(amount); balance=balance.add(amount); }
        void display() { System.out.printf("Account %d | %s | %s | Balance Rs.%s | PIN locked: %s | Frozen: %s%n",number,name,type,balance,locked,frozen); }
    }
    private static final class SavingsAccount extends Account {
        SavingsAccount(long n,long id,String name,BigDecimal b,boolean l,boolean f) { super(n,id,name,"SAVINGS",b,l,f); }
        @Override void withdraw(BigDecimal amount) throws InsufficientFundsException {
            requirePositive(amount); BigDecimal remaining=balance.subtract(amount);
            if(remaining.compareTo(SAVINGS_MIN)<0) throw new InsufficientFundsException("Savings must retain Rs.1000.",SAVINGS_MIN.subtract(remaining));
            balance=remaining;
        }
        BigDecimal interest() { return balance.max(BigDecimal.ZERO).multiply(new BigDecimal("0.04")).setScale(2,RoundingMode.HALF_UP); }
    }
    private static final class CurrentAccount extends Account {
        CurrentAccount(long n,long id,String name,BigDecimal b,boolean l,boolean f) { super(n,id,name,"CURRENT",b,l,f); }
        @Override void withdraw(BigDecimal amount) throws InsufficientFundsException {
            requirePositive(amount); BigDecimal remaining=balance.subtract(amount);
            if(remaining.compareTo(OVERDRAFT.negate())<0) throw new InsufficientFundsException("Current overdraft limit is Rs.5000.",remaining.add(OVERDRAFT).abs());
            balance=remaining;
        }
    }
    private static final class InsufficientFundsException extends Exception {
        final BigDecimal shortfall;
        InsufficientFundsException(String message,BigDecimal shortfall) { super(message); this.shortfall=shortfall.max(BigDecimal.ZERO); }
    }
}
