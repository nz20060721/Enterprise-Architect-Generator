package library;
enum Status { OPEN, CLOSED }
record Order(Status status) {}
class Store { void save() {} }
class Service {
    Store store;
    void start() { run(); }
    void run() { store.save(); }
    void check(boolean ok) { if (ok) { run(); } else { return; } }
}