package dev.ninetwofive.livetowns.domain.culture;

/**
 * Functional category of a building; drives what the village planner builds next and which roles a
 * building can host.
 */
public enum BuildingCategory {
    /** The village's core; holds the ledger. Exactly one per village. */
    TOWN_HALL,
    /** Housing for villagers. */
    HOUSE,
    /** Food production (fields, pens). */
    FARM,
    /** Crafting and raw-material production (smithy, sawmill, quarry). */
    WORKSHOP,
    /** Extra ledger capacity. */
    STORAGE,
    /** Trading with players. */
    MARKET,
    /** Walls, towers and guard posts. */
    DEFENSE,
    /** Religious buildings. */
    TEMPLE,
    /** Paths, wells and other decoration. */
    DECORATION
}
