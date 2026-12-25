// Part of express8java. License: GPL-3.0-only, see LICENSE; credits and additional terms: see NOTICE.
package io.github.ulterior.express8java;

/** A place where there may be a signal. Time: start in s, relative to 0.5 s into the slot. */
record Candidate(float freq, float time, float sync) { }
