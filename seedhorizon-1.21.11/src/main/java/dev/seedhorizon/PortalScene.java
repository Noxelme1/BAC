package dev.seedhorizon;

/** What stands behind a portal. There is none in this version of the game. */
interface PortalScene {
	boolean covers(int cx, int cz, int size, boolean inner);
	boolean portalIn(int x, int z, int size);
}
