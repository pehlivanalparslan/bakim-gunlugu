/// Yanıtlar istek sırasıyla gelmeyebilir. Daha sonra başlayan bir isteğin yanıtı çoktan geldiyse eskisi kullanılmaz.
struct Newest {
    private var asked = 0
    private var shown = 0

    mutating func start() -> Int {
        asked += 1
        return asked
    }

    mutating func accept(_ turn: Int) -> Bool {
        guard turn >= shown else { return false }
        shown = turn
        return true
    }
}
