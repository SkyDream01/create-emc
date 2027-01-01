package dev.createemc.tech;

/** Keep overrides inside a single synchronous GameTest callback. */
public final class SourceFixture implements AutoCloseable {
    private final String exchange = Rules.exchangeBlacklist.get();
    private final String crafting = Rules.craftingBlacklist.get();

    public SourceFixture(String noExchange, String noCrafting) {
        Rules.exchangeBlacklist.set(noExchange);
        Rules.craftingBlacklist.set(noCrafting);
        Prices.reset();
    }

    @Override public void close() {
        Rules.exchangeBlacklist.set(exchange);
        Rules.craftingBlacklist.set(crafting);
        Prices.reset();
    }
}
