import java.io.*;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.stream.Collectors;

/**
 * BIG LIBRARY MANAGEMENT SYSTEM (console application)
 *
 * Features:
 *  - Books with multiple copies, ISBN, year, genre
 *  - Member types (Student / Faculty / General) with different limits and loan periods
 *  - Borrow, return, renew, reserve (waiting queue), fines and fine payment
 *  - Simulated calendar (advance days to test overdue books)
 *  - Admin login for protected actions
 *  - Search, sort, filter, overdue report, top-borrowed report, genre report
 *  - Transaction history
 *  - Save / load to disk (Java serialization)
 *
 * Compile: javac BigLibrarySystem.java
 * Run:     java BigLibrarySystem        (needs Java 16+)
 */

// ====================== ENUMS ======================

enum Genre { FICTION, SCIENCE, HISTORY, TECHNOLOGY, BIOGRAPHY, OTHER }

enum MemberType {
    STUDENT(3, 14), FACULTY(6, 30), GENERAL(2, 7);

    final int maxLoans;
    final int loanDays;

    MemberType(int maxLoans, int loanDays) {
        this.maxLoans = maxLoans;
        this.loanDays = loanDays;
    }
}

enum TxType { ADD_BOOK, REMOVE_BOOK, ADD_MEMBER, REMOVE_MEMBER, BORROW, RETURN, RENEW, RESERVE, FINE_PAID }

// ====================== EXCEPTION ======================

class LibraryException extends Exception {
    public LibraryException(String message) { super(message); }
}

// ====================== MODEL CLASSES ======================

class Transaction implements Serializable {
    private static final long serialVersionUID = 1L;
    private final LocalDate date;
    private final TxType type;
    private final String details;

    Transaction(LocalDate date, TxType type, String details) {
        this.date = date;
        this.type = type;
        this.details = details;
    }

    @Override
    public String toString() {
        return String.format("%s | %-13s | %s", date, type, details);
    }
}

class Book implements Serializable {
    private static final long serialVersionUID = 1L;
    private final int id;
    private final String title;
    private final String author;
    private final String isbn;
    private final Genre genre;
    private final int year;
    private int totalCopies;
    private int availableCopies;
    private int timesBorrowed;
    private final LinkedList<Integer> reservations = new LinkedList<>();

    Book(int id, String title, String author, String isbn, Genre genre, int year, int copies) {
        this.id = id;
        this.title = title;
        this.author = author;
        this.isbn = isbn;
        this.genre = genre;
        this.year = year;
        this.totalCopies = copies;
        this.availableCopies = copies;
    }

    int getId() { return id; }
    String getTitle() { return title; }
    String getAuthor() { return author; }
    String getIsbn() { return isbn; }
    Genre getGenre() { return genre; }
    int getYear() { return year; }
    int getTotalCopies() { return totalCopies; }
    int getAvailableCopies() { return availableCopies; }
    int getTimesBorrowed() { return timesBorrowed; }
    LinkedList<Integer> getReservations() { return reservations; }

    void checkOut() { availableCopies--; timesBorrowed++; }
    void checkIn() { availableCopies++; }

    @Override
    public String toString() {
        return String.format("[%d] %-28s %-20s %-10s %d  copies: %d/%d  reserved: %d",
                id, title, author, genre, year, availableCopies, totalCopies, reservations.size());
    }
}

class Loan implements Serializable {
    private static final long serialVersionUID = 1L;
    private static final int MAX_RENEWALS = 2;
    private final Book book;
    private final LocalDate borrowedOn;
    private LocalDate dueDate;
    private int renewals;

    Loan(Book book, LocalDate borrowedOn, int loanDays) {
        this.book = book;
        this.borrowedOn = borrowedOn;
        this.dueDate = borrowedOn.plusDays(loanDays);
    }

    Book getBook() { return book; }
    LocalDate getBorrowedOn() { return borrowedOn; }
    LocalDate getDueDate() { return dueDate; }
    int getRenewals() { return renewals; }
    boolean canRenew() { return renewals < MAX_RENEWALS; }

    void renew(int days) {
        dueDate = dueDate.plusDays(days);
        renewals++;
    }

    boolean isOverdue(LocalDate today) { return today.isAfter(dueDate); }

    long daysLate(LocalDate today) {
        return Math.max(0, ChronoUnit.DAYS.between(dueDate, today));
    }
}

class Member implements Serializable {
    private static final long serialVersionUID = 1L;
    private final int id;
    private final String name;
    private final MemberType type;
    private final List<Loan> loans = new ArrayList<>();
    private double fineBalance;

    Member(int id, String name, MemberType type) {
        this.id = id;
        this.name = name;
        this.type = type;
    }

    int getId() { return id; }
    String getName() { return name; }
    MemberType getType() { return type; }
    List<Loan> getLoans() { return loans; }
    double getFineBalance() { return fineBalance; }
    void addFine(double amount) { fineBalance += amount; }
    void payFine(double amount) { fineBalance -= amount; }

    boolean hasBook(int bookId) {
        return loans.stream().anyMatch(l -> l.getBook().getId() == bookId);
    }

    @Override
    public String toString() {
        return String.format("[%d] %-15s %-8s loans: %d/%d  fine due: Rs. %.2f",
                id, name, type, loans.size(), type.maxLoans, fineBalance);
    }
}

record ReturnResult(double fine, Member nextInQueue) { }

// ====================== LIBRARY (BUSINESS LOGIC) ======================

class Library implements Serializable {
    private static final long serialVersionUID = 1L;
    static final double FINE_PER_DAY = 2.0;
    static final double FINE_LIMIT = 50.0; // cannot borrow if fines exceed this

    private final Map<Integer, Book> books = new LinkedHashMap<>();
    private final Map<Integer, Member> members = new LinkedHashMap<>();
    private final List<Transaction> history = new ArrayList<>();
    private int nextBookId = 101;
    private int nextMemberId = 1;
    private LocalDate today = LocalDate.now();

    LocalDate getToday() { return today; }

    void advanceDays(int days) { today = today.plusDays(days); }

    private void log(TxType type, String details) {
        history.add(new Transaction(today, type, details));
    }

    // ---------- lookup ----------

    Book findBook(int id) throws LibraryException {
        Book b = books.get(id);
        if (b == null) throw new LibraryException("No book with ID " + id);
        return b;
    }

    Member findMember(int id) throws LibraryException {
        Member m = members.get(id);
        if (m == null) throw new LibraryException("No member with ID " + id);
        return m;
    }

    Collection<Book> allBooks() { return books.values(); }
    Collection<Member> allMembers() { return members.values(); }
    List<Transaction> getHistory() { return history; }

    // ---------- books ----------

    Book addBook(String title, String author, String isbn, Genre genre, int year, int copies)
            throws LibraryException {
        if (copies < 1) throw new LibraryException("Copies must be at least 1.");
        boolean dup = books.values().stream().anyMatch(b -> b.getIsbn().equalsIgnoreCase(isbn));
        if (dup) throw new LibraryException("A book with ISBN " + isbn + " already exists.");
        Book b = new Book(nextBookId++, title, author, isbn, genre, year, copies);
        books.put(b.getId(), b);
        log(TxType.ADD_BOOK, "Added '" + title + "' (" + copies + " copies)");
        return b;
    }

    void removeBook(int id) throws LibraryException {
        Book b = findBook(id);
        if (b.getAvailableCopies() != b.getTotalCopies())
            throw new LibraryException("Cannot remove: some copies are currently issued.");
        books.remove(id);
        log(TxType.REMOVE_BOOK, "Removed '" + b.getTitle() + "'");
    }

    // ---------- members ----------

    Member addMember(String name, MemberType type) {
        Member m = new Member(nextMemberId++, name, type);
        members.put(m.getId(), m);
        log(TxType.ADD_MEMBER, "Registered " + name + " (" + type + ")");
        return m;
    }

    void removeMember(int id) throws LibraryException {
        Member m = findMember(id);
        if (!m.getLoans().isEmpty()) throw new LibraryException("Member still has borrowed books.");
        if (m.getFineBalance() > 0) throw new LibraryException("Member has unpaid fines.");
        members.remove(id);
        log(TxType.REMOVE_MEMBER, "Removed " + m.getName());
    }

    // ---------- circulation ----------

    Loan borrowBook(int memberId, int bookId) throws LibraryException {
        Member m = findMember(memberId);
        Book b = findBook(bookId);

        if (m.getFineBalance() > FINE_LIMIT)
            throw new LibraryException("Fines exceed Rs. " + FINE_LIMIT + ". Please pay before borrowing.");
        if (m.getLoans().stream().anyMatch(l -> l.isOverdue(today)))
            throw new LibraryException("Return your overdue books first.");
        if (m.getLoans().size() >= m.getType().maxLoans)
            throw new LibraryException(m.getType() + " members can borrow only " + m.getType().maxLoans + " books.");
        if (m.hasBook(bookId))
            throw new LibraryException("You already have this book.");
        if (b.getAvailableCopies() == 0)
            throw new LibraryException("No copies available. You can reserve this book.");

        LinkedList<Integer> queue = b.getReservations();
        if (!queue.isEmpty()) {
            if (!queue.peek().equals(memberId))
                throw new LibraryException("This copy is reserved for another member.");
            queue.poll();
        }

        Loan loan = new Loan(b, today, m.getType().loanDays);
        b.checkOut();
        m.getLoans().add(loan);
        log(TxType.BORROW, m.getName() + " borrowed '" + b.getTitle() + "'");
        return loan;
    }

    ReturnResult returnBook(int memberId, int bookId) throws LibraryException {
        Member m = findMember(memberId);
        Loan loan = m.getLoans().stream()
                .filter(l -> l.getBook().getId() == bookId)
                .findFirst()
                .orElseThrow(() -> new LibraryException(m.getName() + " has not borrowed book " + bookId));

        double fine = loan.daysLate(today) * FINE_PER_DAY;
        m.getLoans().remove(loan);
        loan.getBook().checkIn();
        if (fine > 0) m.addFine(fine);
        log(TxType.RETURN, m.getName() + " returned '" + loan.getBook().getTitle() + "'"
                + (fine > 0 ? " (fine Rs. " + fine + ")" : ""));

        Member next = null;
        Integer nextId = loan.getBook().getReservations().peek();
        if (nextId != null && members.containsKey(nextId)) next = members.get(nextId);
        return new ReturnResult(fine, next);
    }

    LocalDate renewBook(int memberId, int bookId) throws LibraryException {
        Member m = findMember(memberId);
        Loan loan = m.getLoans().stream()
                .filter(l -> l.getBook().getId() == bookId)
                .findFirst()
                .orElseThrow(() -> new LibraryException(m.getName() + " has not borrowed book " + bookId));

        if (loan.isOverdue(today)) throw new LibraryException("Overdue books cannot be renewed.");
        if (!loan.canRenew()) throw new LibraryException("Renewal limit reached.");
        if (!loan.getBook().getReservations().isEmpty())
            throw new LibraryException("Another member has reserved this book.");

        loan.renew(m.getType().loanDays);
        log(TxType.RENEW, m.getName() + " renewed '" + loan.getBook().getTitle() + "'");
        return loan.getDueDate();
    }

    int reserveBook(int memberId, int bookId) throws LibraryException {
        Member m = findMember(memberId);
        Book b = findBook(bookId);
        if (b.getAvailableCopies() > 0)
            throw new LibraryException("Copies are available - just borrow it.");
        if (m.hasBook(bookId)) throw new LibraryException("You already have this book.");
        if (b.getReservations().contains(memberId))
            throw new LibraryException("You already reserved this book.");

        b.getReservations().add(memberId);
        log(TxType.RESERVE, m.getName() + " reserved '" + b.getTitle() + "'");
        return b.getReservations().size();
    }

    void payFine(int memberId, double amount) throws LibraryException {
        Member m = findMember(memberId);
        if (amount <= 0) throw new LibraryException("Amount must be positive.");
        if (amount > m.getFineBalance())
            throw new LibraryException(String.format("Only Rs. %.2f is due.", m.getFineBalance()));
        m.payFine(amount);
        log(TxType.FINE_PAID, m.getName() + " paid Rs. " + amount);
    }

    // ---------- search / reports ----------

    List<Book> search(String keyword) {
        String k = keyword.toLowerCase();
        return books.values().stream()
                .filter(b -> b.getTitle().toLowerCase().contains(k)
                        || b.getAuthor().toLowerCase().contains(k)
                        || b.getIsbn().toLowerCase().contains(k))
                .collect(Collectors.toList());
    }

    List<Book> byGenre(Genre g) {
        return books.values().stream().filter(b -> b.getGenre() == g).collect(Collectors.toList());
    }

    List<Book> sorted(Comparator<Book> comparator) {
        return books.values().stream().sorted(comparator).collect(Collectors.toList());
    }

    List<String> overdueReport() {
        List<String> lines = new ArrayList<>();
        for (Member m : members.values()) {
            for (Loan l : m.getLoans()) {
                if (l.isOverdue(today)) {
                    long late = l.daysLate(today);
                    lines.add(String.format("%s - '%s' due %s (%d days late, fine so far Rs. %.2f)",
                            m.getName(), l.getBook().getTitle(), l.getDueDate(), late, late * FINE_PER_DAY));
                }
            }
        }
        return lines;
    }

    List<Book> topBorrowed(int n) {
        return books.values().stream()
                .filter(b -> b.getTimesBorrowed() > 0)
                .sorted(Comparator.comparingInt(Book::getTimesBorrowed).reversed())
                .limit(n)
                .collect(Collectors.toList());
    }

    Map<Genre, Long> countByGenre() {
        return books.values().stream()
                .collect(Collectors.groupingBy(Book::getGenre, TreeMap::new, Collectors.counting()));
    }

    double totalFinesOutstanding() {
        return members.values().stream().mapToDouble(Member::getFineBalance).sum();
    }
}

// ====================== MAIN APPLICATION ======================

public class BigLibrarySystem {
    private static final String DATA_FILE = "library.dat";
    private static final String ADMIN_PASSWORD = "admin123";

    private static final Scanner sc = new Scanner(System.in);
    private static Library library;
    private static boolean admin = false;

    public static void main(String[] args) {
        library = loadOrSeed();
        System.out.println("Welcome to the Library Management System");

        boolean running = true;
        while (running) {
            System.out.println("\n===== MAIN MENU  (today: " + library.getToday()
                    + (admin ? ", ADMIN" : "") + ") =====");
            System.out.println("1. Books");
            System.out.println("2. Members");
            System.out.println("3. Circulation (borrow / return / renew / reserve)");
            System.out.println("4. Reports");
            System.out.println("5. System (admin login, save, advance date)");
            System.out.println("0. Save & Exit");
            int choice = readInt("Choose: ");
            try {
                switch (choice) {
                    case 1 -> bookMenu();
                    case 2 -> memberMenu();
                    case 3 -> circulationMenu();
                    case 4 -> reportMenu();
                    case 5 -> systemMenu();
                    case 0 -> running = false;
                    default -> System.out.println("Invalid option.");
                }
            } catch (LibraryException e) {
                System.out.println("Error: " + e.getMessage());
            }
        }
        save();
        System.out.println("Data saved. Goodbye!");
    }

    // ---------- menus ----------

    private static void bookMenu() throws LibraryException {
        System.out.println("\n-- BOOKS --");
        System.out.println("1. List all   2. Search   3. Filter by genre   4. Sort");
        System.out.println("5. Add book (admin)   6. Remove book (admin)");
        switch (readInt("Choose: ")) {
            case 1 -> library.allBooks().forEach(System.out::println);
            case 2 -> printBooks(library.search(readLine("Keyword (title/author/ISBN): ")));
            case 3 -> printBooks(library.byGenre(readGenre()));
            case 4 -> sortBooks();
            case 5 -> { requireAdmin(); addBook(); }
            case 6 -> {
                requireAdmin();
                library.removeBook(readInt("Book ID to remove: "));
                System.out.println("Book removed.");
            }
            default -> System.out.println("Invalid option.");
        }
    }

    private static void memberMenu() throws LibraryException {
        System.out.println("\n-- MEMBERS --");
        System.out.println("1. List all   2. Register   3. View a member's loans   4. Pay fine");
        System.out.println("5. Remove member (admin)");
        switch (readInt("Choose: ")) {
            case 1 -> library.allMembers().forEach(System.out::println);
            case 2 -> {
                String name = readLine("Name: ");
                System.out.println("Types: " + Arrays.toString(MemberType.values()));
                MemberType type;
                try {
                    type = MemberType.valueOf(readLine("Type: ").trim().toUpperCase());
                } catch (IllegalArgumentException e) {
                    type = MemberType.GENERAL;
                    System.out.println("Unknown type, using GENERAL.");
                }
                System.out.println("Registered: " + library.addMember(name, type));
            }
            case 3 -> showLoans(library.findMember(readInt("Member ID: ")));
            case 4 -> {
                int id = readInt("Member ID: ");
                double amt = readDouble("Amount: ");
                library.payFine(id, amt);
                System.out.println("Payment recorded.");
            }
            case 5 -> {
                requireAdmin();
                library.removeMember(readInt("Member ID to remove: "));
                System.out.println("Member removed.");
            }
            default -> System.out.println("Invalid option.");
        }
    }

    private static void circulationMenu() throws LibraryException {
        System.out.println("\n-- CIRCULATION --");
        System.out.println("1. Borrow   2. Return   3. Renew   4. Reserve");
        int choice = readInt("Choose: ");
        if (choice < 1 || choice > 4) {
            System.out.println("Invalid option.");
            return;
        }
        int memberId = readInt("Member ID: ");
        int bookId = readInt("Book ID: ");

        switch (choice) {
            case 1 -> {
                Loan loan = library.borrowBook(memberId, bookId);
                System.out.println("Issued '" + loan.getBook().getTitle() + "'. Due on " + loan.getDueDate());
            }
            case 2 -> {
                ReturnResult r = library.returnBook(memberId, bookId);
                System.out.println(r.fine() > 0
                        ? String.format("Returned late. Fine added: Rs. %.2f", r.fine())
                        : "Returned on time.");
                if (r.nextInQueue() != null)
                    System.out.println("Notify " + r.nextInQueue().getName() + ": your reserved book is available.");
            }
            case 3 -> System.out.println("Renewed. New due date: " + library.renewBook(memberId, bookId));
            case 4 -> System.out.println("Reserved. Queue position: " + library.reserveBook(memberId, bookId));
        }
    }

    private static void reportMenu() {
        System.out.println("\n-- REPORTS --");
        System.out.println("1. Overdue books   2. Top borrowed   3. Books per genre");
        System.out.println("4. Outstanding fines   5. Transaction history");
        switch (readInt("Choose: ")) {
            case 1 -> {
                List<String> lines = library.overdueReport();
                if (lines.isEmpty()) System.out.println("No overdue books.");
                else lines.forEach(System.out::println);
            }
            case 2 -> {
                List<Book> top = library.topBorrowed(5);
                if (top.isEmpty()) System.out.println("Nothing borrowed yet.");
                else top.forEach(b -> System.out.println(b.getTimesBorrowed() + " times - " + b.getTitle()));
            }
            case 3 -> library.countByGenre().forEach((g, c) -> System.out.println(g + ": " + c));
            case 4 -> System.out.printf("Total outstanding fines: Rs. %.2f%n", library.totalFinesOutstanding());
            case 5 -> {
                List<Transaction> h = library.getHistory();
                int from = Math.max(0, h.size() - 20);
                System.out.println("(last " + (h.size() - from) + " transactions)");
                h.subList(from, h.size()).forEach(System.out::println);
            }
            default -> System.out.println("Invalid option.");
        }
    }

    private static void systemMenu() throws LibraryException {
        System.out.println("\n-- SYSTEM --");
        System.out.println("1. Admin login   2. Admin logout   3. Save now   4. Advance date (admin)");
        switch (readInt("Choose: ")) {
            case 1 -> {
                if (readLine("Password: ").equals(ADMIN_PASSWORD)) {
                    admin = true;
                    System.out.println("Admin mode enabled.");
                } else {
                    System.out.println("Wrong password.");
                }
            }
            case 2 -> { admin = false; System.out.println("Logged out."); }
            case 3 -> save();
            case 4 -> {
                requireAdmin();
                library.advanceDays(readInt("Days to advance: "));
                System.out.println("Date is now " + library.getToday());
            }
            default -> System.out.println("Invalid option.");
        }
    }

    // ---------- helpers ----------

    private static void addBook() throws LibraryException {
        String title = readLine("Title: ");
        String author = readLine("Author: ");
        String isbn = readLine("ISBN: ");
        Genre genre = readGenre();
        int year = readInt("Year: ");
        int copies = readInt("Copies: ");
        System.out.println("Added: " + library.addBook(title, author, isbn, genre, year, copies));
    }

    private static void sortBooks() {
        System.out.println("1. Title   2. Author   3. Year (newest first)");
        Comparator<Book> cmp = switch (readInt("Sort by: ")) {
            case 2 -> Comparator.comparing(Book::getAuthor, String.CASE_INSENSITIVE_ORDER);
            case 3 -> Comparator.comparingInt(Book::getYear).reversed();
            default -> Comparator.comparing(Book::getTitle, String.CASE_INSENSITIVE_ORDER);
        };
        printBooks(library.sorted(cmp));
    }

    private static void showLoans(Member m) {
        System.out.println(m);
        if (m.getLoans().isEmpty()) {
            System.out.println("  (no books borrowed)");
            return;
        }
        for (Loan l : m.getLoans()) {
            System.out.printf("  '%s' due %s%s, renewals: %d%n", l.getBook().getTitle(), l.getDueDate(),
                    l.isOverdue(library.getToday()) ? " [OVERDUE]" : "", l.getRenewals());
        }
    }

    private static void printBooks(List<Book> books) {
        if (books.isEmpty()) System.out.println("No books found.");
        else books.forEach(System.out::println);
    }

    private static void requireAdmin() throws LibraryException {
        if (!admin) throw new LibraryException("Admin login required (System menu).");
    }

    private static Genre readGenre() {
        System.out.println("Genres: " + Arrays.toString(Genre.values()));
        try {
            return Genre.valueOf(readLine("Genre: ").trim().toUpperCase());
        } catch (IllegalArgumentException e) {
            System.out.println("Unknown genre, using OTHER.");
            return Genre.OTHER;
        }
    }

    private static String readLine(String prompt) {
        System.out.print(prompt);
        return sc.hasNextLine() ? sc.nextLine() : "";
    }

    private static int readInt(String prompt) {
        while (true) {
            if (!sc.hasNextLine()) return 0; // end of input -> behave like "exit"
            try {
                return Integer.parseInt(readLine(prompt).trim());
            } catch (NumberFormatException e) {
                System.out.println("Please enter a whole number.");
            }
        }
    }

    private static double readDouble(String prompt) {
        while (true) {
            if (!sc.hasNextLine()) return 0;
            try {
                return Double.parseDouble(readLine(prompt).trim());
            } catch (NumberFormatException e) {
                System.out.println("Please enter a number.");
            }
        }
    }

    // ---------- persistence ----------

    private static void save() {
        try (ObjectOutputStream out = new ObjectOutputStream(new FileOutputStream(DATA_FILE))) {
            out.writeObject(library);
            System.out.println("Saved to " + DATA_FILE);
        } catch (IOException e) {
            System.out.println("Could not save: " + e.getMessage());
        }
    }

    private static Library loadOrSeed() {
        File f = new File(DATA_FILE);
        if (f.exists()) {
            try (ObjectInputStream in = new ObjectInputStream(new FileInputStream(f))) {
                System.out.println("Loaded existing data from " + DATA_FILE);
                return (Library) in.readObject();
            } catch (IOException | ClassNotFoundException e) {
                System.out.println("Could not load saved data (" + e.getMessage() + "). Starting fresh.");
            }
        }
        return seedData();
    }

    private static Library seedData() {
        Library lib = new Library();
        try {
            lib.addBook("Clean Code", "Robert C. Martin", "9780132350884", Genre.TECHNOLOGY, 2008, 2);
            lib.addBook("Effective Java", "Joshua Bloch", "9780134685991", Genre.TECHNOLOGY, 2018, 1);
            lib.addBook("A Brief History of Time", "Stephen Hawking", "9780553380163", Genre.SCIENCE, 1988, 2);
            lib.addBook("Cosmos", "Carl Sagan", "9780345539434", Genre.SCIENCE, 1980, 1);
            lib.addBook("Sapiens", "Yuval Noah Harari", "9780062316097", Genre.HISTORY, 2011, 2);
            lib.addBook("The Alchemist", "Paulo Coelho", "9780062315007", Genre.FICTION, 1988, 3);
            lib.addBook("Wings of Fire", "A.P.J. Abdul Kalam", "9788173711466", Genre.BIOGRAPHY, 1999, 2);
            lib.addBook("The Pragmatic Programmer", "Andrew Hunt", "9780135957059", Genre.TECHNOLOGY, 2019, 1);
        } catch (LibraryException e) {
            throw new IllegalStateException(e);
        }
        lib.addMember("Arun", MemberType.STUDENT);
        lib.addMember("Meena", MemberType.FACULTY);
        lib.addMember("Karthik", MemberType.GENERAL);
        return lib;
    }
}
