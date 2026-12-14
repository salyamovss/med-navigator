package kg.mednav.model;

import java.util.List;

/**
 * Клиника из реестра. type: "gov" (ЦСМ и больницы, запись через Sanarip) или "private".
 * Название, адрес и координаты из открытых данных: source = OpenStreetMap или Overture Maps (osm = n123/w123/r123).
 */
public record Clinic(int id, String name, String type, String region, String city, String district, String address,
                     double lat, double lon, String hours, String phone,
                     List<Service> services, List<Review> reviews, String bookingUrl, String osm, String source) {

    public record Service(String specialty, int price, String doctor) {}

    public record Review(int rating, String text, String author) {}

    public Service service(String specialtyId) {
        return services.stream().filter(s -> s.specialty().equals(specialtyId)).findFirst().orElse(null);
    }

    public double rating() {
        return reviews.stream().mapToInt(Review::rating).average().orElse(0);
    }

    public boolean isGov() {
        return "gov".equals(type);
    }
}
