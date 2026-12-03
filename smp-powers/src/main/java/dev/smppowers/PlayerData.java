package dev.smppowers;

/** Saved per player in config/smppowers/players.json. */
public class PlayerData {
    public String power;            // Power id, null until first join
    public int level = 1;           // 1 to maxLevel
    public int charge = 0;          // 0 to 100
    public long abilityReadyAt = 0; // epoch milliseconds, so cooldowns keep counting while offline
    public String name;             // last known name, for the leaderboard
    public int kills;               // player kills, for the leaderboard
    public boolean frozen;          // staff froze this player's abilities
    public long mutedUntil;         // staff mute, epoch milliseconds (Long.MAX_VALUE = no end)
    public int warns;               // staff warnings
    public boolean stealth;         // Shade toggle: permanent plain invisibility, no particles
    public boolean reveal;          // a /rerollall happened while offline, play the reveal on next join
    public String tideUltimate;     // "riptide" or "trident", null = not chosen yet (reset on reroll)
    public long[] slotReadyAt = new long[5]; // cooldowns for /ability 2, 3 and 4 (index = slot number)
}
