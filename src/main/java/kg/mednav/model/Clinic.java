package kg.mednav.model;

import java.util.List;

/** Клиника из реестра (название, адрес и координаты из OpenStreetMap, osm = n123/w123/r123). type: "gov" (ЦСМ, запись через Sanarip) или "private". */
public record Clinic(int id, String name, String type, String district, String address,
                     double lat, double lon, String hours, String phone,
                     List<Service> services, List<Review> reviews, String bookingUrl, String osm) {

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
