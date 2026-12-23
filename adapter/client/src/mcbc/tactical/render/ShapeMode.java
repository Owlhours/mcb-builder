package mcbc.tactical.render;

/** What of a box is drawn: its edges, its faces, or both. */
public enum ShapeMode {
    Lines, Sides, Both;

    public boolean lines() { return this != Sides; }

    public boolean sides() { return this != Lines; }
}
