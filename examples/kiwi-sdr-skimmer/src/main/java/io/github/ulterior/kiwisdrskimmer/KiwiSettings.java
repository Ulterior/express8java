// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.kiwisdrskimmer;

/** What to receive.
 *
 * @param address the receiver, or null for those of the list
 * @param password only sent to the address */
record KiwiSettings(Receiver address, double freqKhz, int centreHz, int widthHz, String user, String password) { }
