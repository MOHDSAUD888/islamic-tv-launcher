package com.gathin.tvhome;

import android.content.Context;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.List;

/**
 * Places named on the Live Satellite map. Like a web map, more appear as the map zooms in: tier 0 from the start,
 * tier 1 from zoom 2, tier 2 from zoom 4; then towns from GeoNames (assets/satellite/towns.tsv, every place of 15,000
 * people or more in the map's region, largest first), smaller ones the closer the map is.
 */
final class Cities {

    static final class City {
        final String name;
        final double lat, lon;
        final int tier;
        /** The name goes on the left of the dot, so close neighbours do not overlap at zoom 0. */
        final boolean left;

        City(String name, double lat, double lon, int tier, boolean left) {
            this.name = name;
            this.lat = lat;
            this.lon = lon;
            this.tier = tier;
            this.left = left;
        }
    }

    private static final List<City> ALL = new ArrayList<>();

    private static void add(int tier, String name, double lat, double lon) {
        ALL.add(new City(name, lat, lon, tier, false));
    }

    static {
        ALL.add(new City("Bengaluru", 12.97, 77.59, 0, true));
        ALL.add(new City("Ahmedabad", 23.02, 72.57, 0, true));
        ALL.add(new City("Lahore", 31.55, 74.34, 0, true));
        add(0, "New Delhi", 28.61, 77.21);
        add(0, "Mumbai", 19.08, 72.88);
        add(0, "Kolkata", 22.57, 88.36);
        add(0, "Chennai", 13.08, 80.27);
        add(0, "Hyderabad", 17.39, 78.49);
        add(0, "Jaipur", 26.91, 75.79);
        add(0, "Patna", 25.59, 85.14);
        add(0, "Karachi", 24.86, 67.01);
        add(0, "Dhaka", 23.81, 90.41);
        add(0, "Kathmandu", 27.72, 85.32);
        add(0, "Colombo", 6.93, 79.86);
        add(0, "Dubai", 25.20, 55.27);
        add(0, "Muscat", 23.59, 58.41);
        add(0, "Kabul", 34.56, 69.21);
        add(0, "Bangkok", 13.76, 100.50);
        add(0, "Yangon", 16.87, 96.20);
        add(0, "Srinagar", 34.08, 74.80);
        add(0, "Bhopal", 23.26, 77.41);
        add(0, "Guwahati", 26.14, 91.74);
        add(0, "Thiruvananthapuram", 8.52, 76.94);
        add(1, "Pune", 18.52, 73.86);
        add(1, "Surat", 21.17, 72.83);
        add(1, "Nagpur", 21.15, 79.09);
        add(1, "Indore", 22.72, 75.86);
        add(1, "Kanpur", 26.45, 80.33);
        add(1, "Varanasi", 25.32, 82.97);
        add(1, "Chandigarh", 30.73, 76.78);
        add(1, "Bhubaneswar", 20.30, 85.82);
        add(1, "Visakhapatnam", 17.69, 83.22);
        add(1, "Raipur", 21.25, 81.63);
        add(1, "Ranchi", 23.34, 85.31);
        add(1, "Dehradun", 30.32, 78.03);
        add(1, "Shimla", 31.10, 77.17);
        add(1, "Leh", 34.15, 77.58);
        add(1, "Kochi", 9.93, 76.27);
        add(1, "Panaji", 15.49, 73.83);
        add(1, "Madurai", 9.93, 78.12);
        add(1, "Vijayawada", 16.51, 80.65);
        add(1, "Amritsar", 31.63, 74.87);
        add(1, "Jodhpur", 26.24, 73.02);
        add(1, "Gangtok", 27.33, 88.61);
        add(1, "Shillong", 25.57, 91.88);
        add(1, "Imphal", 24.82, 93.94);
        add(1, "Agartala", 23.83, 91.29);
        add(1, "Port Blair", 11.62, 92.73);
        add(1, "Islamabad", 33.69, 73.05);
        add(1, "Thimphu", 27.47, 89.64);
        // Coastal towns, so the shore is named as it is zoomed into.
        add(1, "Kakinada", 16.99, 82.25);
        add(1, "Nellore", 14.44, 79.99);
        add(1, "Puri", 19.81, 85.83);
        add(1, "Kanyakumari", 8.08, 77.54);
        add(1, "Thoothukudi", 8.76, 78.13);
        add(1, "Porbandar", 21.64, 69.61);
        add(1, "Dwarka", 22.24, 68.97);
        add(1, "Ratnagiri", 16.99, 73.31);
        add(1, "Karwar", 14.81, 74.13);
        add(1, "Chittagong", 22.36, 91.78);
        add(1, "Jaffna", 9.66, 80.01);
        add(1, "Trincomalee", 8.57, 81.23);
        add(2, "Machilipatnam", 16.19, 81.14);
        add(2, "Ongole", 15.50, 80.05);
        add(2, "Srikakulam", 18.30, 83.90);
        add(2, "Paradip", 20.32, 86.61);
        add(2, "Gopalpur", 19.26, 84.91);
        add(2, "Balasore", 21.49, 86.93);
        add(2, "Digha", 21.63, 87.51);
        add(2, "Haldia", 22.06, 88.07);
        add(2, "Nagapattinam", 10.77, 79.84);
        add(2, "Cuddalore", 11.75, 79.75);
        add(2, "Rameswaram", 9.29, 79.31);
        add(2, "Kollam", 8.89, 76.61);
        add(2, "Alappuzha", 9.50, 76.34);
        add(2, "Kannur", 11.87, 75.37);
        add(2, "Udupi", 13.34, 74.75);
        add(2, "Bhatkal", 13.97, 74.56);
        add(2, "Alibag", 18.64, 72.87);
        add(2, "Daman", 20.40, 72.83);
        add(2, "Bhavnagar", 21.76, 72.15);
        add(2, "Veraval", 20.91, 70.37);
        add(2, "Jamnagar", 22.47, 70.06);
        add(2, "Kandla", 23.03, 70.22);
        add(2, "Mandvi", 22.83, 69.35);
        add(2, "Kavaratti", 10.57, 72.64);
        add(2, "Car Nicobar", 9.16, 92.82);
        add(2, "Cox's Bazar", 21.43, 92.01);
        add(2, "Gwadar", 25.13, 62.32);
        add(2, "Male", 4.18, 73.51);
        add(2, "Agra", 27.18, 78.01);
        add(2, "Prayagraj", 25.44, 81.85);
        add(2, "Gorakhpur", 26.76, 83.37);
        add(2, "Bareilly", 28.37, 79.43);
        add(2, "Meerut", 28.98, 77.71);
        add(2, "Aligarh", 27.88, 78.08);
        add(2, "Ayodhya", 26.79, 82.20);
        add(2, "Jhansi", 25.45, 78.57);
        add(2, "Gwalior", 26.22, 78.18);
        add(2, "Jabalpur", 23.18, 79.99);
        add(2, "Udaipur", 24.59, 73.71);
        add(2, "Bikaner", 28.02, 73.31);
        add(2, "Ludhiana", 30.90, 75.86);
        add(2, "Haridwar", 29.95, 78.16);
        add(2, "Rajkot", 22.30, 70.80);
        add(2, "Vadodara", 22.31, 73.18);
        add(2, "Nashik", 20.00, 73.79);
        add(2, "Aurangabad", 19.88, 75.34);
        add(2, "Mangaluru", 12.91, 74.86);
        add(2, "Mysuru", 12.30, 76.64);
        add(2, "Coimbatore", 11.02, 76.96);
        add(2, "Tiruchirappalli", 10.79, 78.70);
        add(2, "Puducherry", 11.94, 79.81);
        add(2, "Gaya", 24.79, 85.00);
        add(2, "Siliguri", 26.73, 88.40);
        add(2, "Dibrugarh", 27.47, 94.91);
        add(2, "Aizawl", 23.73, 92.72);
        add(2, "Kohima", 25.67, 94.11);
        add(2, "Itanagar", 27.08, 93.61);
        add(2, "Jammu", 32.73, 74.86);
        add(2, "Durgapur", 23.52, 87.31);
        add(2, "Cuttack", 20.46, 85.88);
        add(2, "Warangal", 17.97, 79.59);
        add(2, "Tirupati", 13.63, 79.42);
        add(2, "Kozhikode", 11.26, 75.78);
        add(2, "Hubballi", 15.36, 75.12);
        add(2, "Kota", 25.21, 75.86);
        add(2, "Ajmer", 26.45, 74.64);
        add(2, "Moradabad", 28.84, 78.77);
    }

    /** The smallest town named at each zoom level; none at the first two. */
    private static final int[] MIN_POPULATION = {Integer.MAX_VALUE, 1_000_000, 500_000, 200_000, 80_000, 30_000, 15_000};
    /** At most this many places in one area: more would only be dropped as overlapping. */
    private static final int MAX_PLACES = 90;

    private static String[] townNames;
    private static float[] townLat, townLon;
    private static int[] townPop;

    private Cities() {
    }

    /** Reads the towns once per process. */
    static synchronized void load(Context context) {
        if (townNames != null) return;
        List<String> names = new ArrayList<>();
        List<float[]> at = new ArrayList<>();
        List<Integer> pops = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                context.getAssets().open("satellite/towns.tsv"), "UTF-8"), 65536)) {
            String line;
            while ((line = in.readLine()) != null) {
                String[] f = line.split("\t");
                if (f.length < 4) continue;
                names.add(f[0]);
                at.add(new float[]{Float.parseFloat(f[1]), Float.parseFloat(f[2])});
                pops.add(Integer.parseInt(f[3]));
            }
        } catch (Exception e) {
            // the named places alone still work
        }
        townLat = new float[at.size()];
        townLon = new float[at.size()];
        townPop = new int[at.size()];
        for (int i = 0; i < at.size(); i++) {
            townLat[i] = at.get(i)[0];
            townLon[i] = at.get(i)[1];
            townPop[i] = pops.get(i);
        }
        townNames = names.toArray(new String[0]);
    }

    /** The places to name in this area, the most important first. */
    static List<City> visible(MapArea area) {
        int maxTier = area.zoom >= 4 ? 2 : area.zoom >= 2 ? 1 : 0;
        List<City> out = new ArrayList<>();
        for (int tier = 0; tier <= maxTier; tier++) {
            for (City c : ALL) if (c.tier == tier && area.contains(c.lat, c.lon)) out.add(c);
        }
        String[] names = townNames;
        if (names == null) return out;
        int min = MIN_POPULATION[Math.min(area.zoom, MIN_POPULATION.length - 1)];
        // The towns are largest first, so the first ones in the area are the ones to keep.
        for (int i = 0; i < names.length && out.size() < MAX_PLACES; i++) {
            if (townPop[i] < min) break;
            if (!area.contains(townLat[i], townLon[i])) continue;
            boolean known = false;
            for (City c : out) {
                known |= c.name.equalsIgnoreCase(names[i])
                        || Math.abs(c.lat - townLat[i]) < 0.08 && Math.abs(c.lon - townLon[i]) < 0.08;
            }
            if (!known) out.add(new City(names[i], townLat[i], townLon[i], 3, false));
        }
        return out;
    }

    static double[][] coords(List<City> cities) {
        double[][] out = new double[cities.size()][];
        for (int i = 0; i < out.length; i++) out[i] = new double[]{cities.get(i).lat, cities.get(i).lon};
        return out;
    }
}
