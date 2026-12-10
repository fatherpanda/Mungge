package com.fnthero.manhwacloud.archive;

import java.util.Comparator;

/**
 * Natural sort comparator for archive page filenames (e.g. "2.jpg" < "10.jpg"),
 * supporting Korean, Japanese, and English paths with case-insensitive non-digit comparison.
 */
public final class NaturalFilenameComparator implements Comparator<String> {

    public static final NaturalFilenameComparator INSTANCE = new NaturalFilenameComparator();

    private NaturalFilenameComparator() {
    }

    @Override
    public int compare(String a, String b) {
        if (a == b) {
            return 0;
        }
        if (a == null) {
            return -1;
        }
        if (b == null) {
            return 1;
        }

        int i = 0;
        int j = 0;
        int lenA = a.length();
        int lenB = b.length();

        while (i < lenA && j < lenB) {
            char chA = a.charAt(i);
            char chB = b.charAt(j);

            boolean digitA = Character.isDigit(chA);
            boolean digitB = Character.isDigit(chB);

            if (digitA && digitB) {
                int startA = i;
                while (i < lenA && Character.isDigit(a.charAt(i))) {
                    i++;
                }
                int startB = j;
                while (j < lenB && Character.isDigit(b.charAt(j))) {
                    j++;
                }

                int cmp = compareNumericChunks(a, startA, i, b, startB, j);
                if (cmp != 0) {
                    return cmp;
                }
            } else {
                int cmp = Character.compare(Character.toLowerCase(chA), Character.toLowerCase(chB));
                if (cmp != 0) {
                    return cmp;
                }
                i++;
                j++;
            }
        }

        return Integer.compare(lenA - i, lenB - j);
    }

    private static int compareNumericChunks(
            String a, int startA, int endA,
            String b, int startB, int endB
    ) {
        int nzA = startA;
        while (nzA < endA && a.charAt(nzA) == '0') {
            nzA++;
        }
        int nzB = startB;
        while (nzB < endB && b.charAt(nzB) == '0') {
            nzB++;
        }

        int sigLenA = endA - nzA;
        int sigLenB = endB - nzB;
        if (sigLenA != sigLenB) {
            return Integer.compare(sigLenA, sigLenB);
        }

        for (int k = 0; k < sigLenA; k++) {
            int cmp = Character.compare(a.charAt(nzA + k), b.charAt(nzB + k));
            if (cmp != 0) {
                return cmp;
            }
        }

        // Tie-breaker: shorter leading-zero representation first (e.g. "1" before "01")
        return Integer.compare(endA - startA, endB - startB);
    }
}
