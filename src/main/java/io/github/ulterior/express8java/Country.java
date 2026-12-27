// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

/** What is known about the country of a callsign.
 *
 * @param name full name, as in cty.dat
 * @param prefix its main prefix
 * @param continent EU, AS, AF, NA, SA, OC or AN
 * @param cqZone CQ zone
 * @param ituZone ITU zone
 * @param latitude degrees north
 * @param longitude degrees east
 * @param utcOffset local time in hours ahead of UTC
 * @param waeOnly only the Worked All Europe award counts it as a country */
public record Country(String name, String prefix, String continent, int cqZone, int ituZone, double latitude, double longitude, double utcOffset,
    boolean waeOnly) { }
