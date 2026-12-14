package kg.mednav.data;

import kg.mednav.ai.ReviewSummarizer;
import kg.mednav.model.Clinic;
import org.springframework.stereotype.Service;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Поиск и ранжирование клиник по всему Кыргызстану, слоты и заявки на запись.
 * Слоты синтетические, заявки в памяти. Статусы заявки: NEW, CONFIRMED, DECLINED, CANCELLED (отменил пациент),
 * DONE (приём состоялся), NO_SHOW (не пришёл).
 */
@Service
public class ClinicService {
    /** Площадь Ала-Тоо: точка по умолчанию, если пользователь не дал геолокацию. */
    public static final double CENTER_LAT = 42.8765, CENTER_LON = 74.6044;

    private final DataStore data;
    private final Set<String> booked = ConcurrentHashMap.newKeySet();
    private final List<Booking> bookings = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger bookingSeq = new AtomicInteger(1000);

    public ClinicService(DataStore data) {
        this.data = data;
    }

    public record Query(String specialty, String type, String region, String city, String district, Integer maxPrice,
                        Double lat, Double lon, String sort, boolean kg) {
        public Query(String specialty, String type, String district, Integer maxPrice, Double lat, Double lon, String sort) {
            this(specialty, type, null, null, district, maxPrice, lat, lon, sort, false);
        }
    }

    public record Card(int id, String name, String type, String region, String city, String district, String address, double lat, double lon,
                       String hours, String phone, double rating, int reviewCount, double distanceKm,
                       Integer price, String doctor, List<String> specialties, String reviewSummary,
                       double score, List<String> scoreReasons, String bookingUrl) {}

    /** Заявка на приём. status: NEW (ждёт клинику), CONFIRMED, DECLINED. */
    public record Booking(String code, String userId, int clinicId, String clinicName, String clinicAddress,
                          String specialty, String date, String time, String name, String phone, String comment,
                          String status, String createdAt, String note) {
        Booking withStatus(String newStatus, String newNote) {
            return new Booking(code, userId, clinicId, clinicName, clinicAddress, specialty, date, time, name, phone,
                    comment, newStatus, createdAt, newNote);
        }
    }

    public List<Card> search(Query q) {
        double[] center = center(q.city(), q.region());
        double lat = q.lat() == null ? center[0] : q.lat();
        double lon = q.lon() == null ? center[1] : q.lon();
        List<Card> out = new ArrayList<>();
        for (Clinic c : data.clinics()) {
            if (q.region() != null && !q.region().isBlank() && !q.region().equals(c.region())) continue;
            if (q.city() != null && !q.city().isBlank() && !q.city().equals(c.city())) continue;
            Clinic.Service s = q.specialty() == null || q.specialty().isBlank() ? null : c.service(q.specialty());
            if (q.specialty() != null && !q.specialty().isBlank() && s == null) continue;
            if (q.type() != null && !q.type().isBlank() && !q.type().equals(c.type())) continue;
            if (q.district() != null && !q.district().isBlank() && !q.district().equals(c.district())) continue;
            Integer price = s == null ? null : s.price();
            if (q.maxPrice() != null && price != null && price > q.maxPrice()) continue;
            out.add(card(c, s, distanceKm(lat, lon, c.lat(), c.lon()), q.kg()));
        }
        Comparator<Card> cmp = switch (q.sort() == null ? "ai" : q.sort()) {
            case "price" -> Comparator.comparing((Card c) -> c.price() == null ? 0 : c.price());
            case "rating" -> Comparator.comparingDouble(Card::rating).reversed();
            case "distance" -> Comparator.comparingDouble(Card::distanceKm);
            default -> Comparator.comparingDouble(Card::score).reversed();
        };
        out.sort(cmp);
        return out;
    }

    /** Центр поиска: центр выбранного города или области (среднее по клиникам), иначе площадь Ала-Тоо. */
    public double[] center(String city, String region) {
        List<Clinic> in = data.clinics().stream()
                .filter(c -> (city == null || city.isBlank() || city.equals(c.city()))
                        && (region == null || region.isBlank() || region.equals(c.region()))).toList();
        if ((city == null || city.isBlank()) && (region == null || region.isBlank()) || in.isEmpty()
                || "Бишкек".equals(city) || "Бишкек".equals(region)) return new double[]{CENTER_LAT, CENTER_LON};
        return new double[]{in.stream().mapToDouble(Clinic::lat).average().orElse(CENTER_LAT),
                in.stream().mapToDouble(Clinic::lon).average().orElse(CENTER_LON)};
    }

    /** Города и области, где есть клиники: для фильтра «где искать». */
    public List<Map<String, Object>> places() {
        Map<String, Map<String, Integer>> byRegion = new LinkedHashMap<>();
        data.clinics().forEach(c -> byRegion.computeIfAbsent(c.region(), k -> new TreeMap<>()).merge(c.city(), 1, Integer::sum));
        List<Map<String, Object>> out = new ArrayList<>();
        byRegion.forEach((r, cities) -> out.add(Map.of("region", r, "cities", cities.keySet(),
                "count", cities.values().stream().mapToInt(Integer::intValue).sum())));
        return out;
    }

    public Card card(Clinic c, Clinic.Service s, double km) {
        return card(c, s, km, false);
    }

    public Card card(Clinic c, Clinic.Service s, double km, boolean kg) {
        double rating = c.rating();
        // AI-ранжирование: взвешенная сумма понятных факторов, каждый в [0..1].
        double fRating = rating / 5.0;
        double fDist = 1.0 / (1.0 + km / 2.5);
        double fPrice = s == null ? 0.5 : 1.0 - Math.min(s.price(), 4000) / 4000.0;
        double fVolume = Math.min(c.reviews().size(), 10) / 10.0;
        ReviewSummarizer.Summary summary = ReviewSummarizer.summarize(c, kg);
        double fQueue = summary.complaintIds().contains("queue") ? 0 : 1;
        double score = 0.35 * fRating + 0.25 * fDist + 0.2 * fPrice + 0.1 * fVolume + 0.1 * fQueue;
        List<String> reasons = new ArrayList<>();
        if (rating >= 4.2) reasons.add(kg ? "рейтинги жогору" : "высокий рейтинг");
        if (km < 2.5) reasons.add(kg ? "жакын" : "рядом");
        if (s != null && s.price() == 0) reasons.add(kg ? "жолдомо менен акысыз" : "бесплатно по направлению");
        else if (s != null && s.price() <= 1300) reasons.add(kg ? "кабыл алуу арзан" : "недорогой приём");
        if (fQueue == 0) reasons.add(kg ? "пикирлерде кезекке нааразы" : "в отзывах жалуются на очереди");
        return new Card(c.id(), c.name(), c.type(), c.region(), c.city(), c.district(), c.address(), c.lat(), c.lon(), c.hours(),
                c.phone(), Math.round(rating * 10) / 10.0, c.reviews().size(), Math.round(km * 10) / 10.0,
                s == null ? null : s.price(), s == null ? null : s.doctor(),
                c.services().stream().map(Clinic.Service::specialty).toList(), summary.text(),
                Math.round(score * 100) / 100.0, reasons, c.bookingUrl());
    }

    static double distanceKm(double lat1, double lon1, double lat2, double lon2) {
        double r = 6371, dLat = Math.toRadians(lat2 - lat1), dLon = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2) + Math.cos(Math.toRadians(lat1))
                * Math.cos(Math.toRadians(lat2)) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2 * r * Math.asin(Math.sqrt(a));
    }

    public record Day(String date, String label, List<String> times) {}

    /** Свободные слоты на 3 рабочих дня вперёд. Детерминированно «случайные», минус уже занятые. */
    public List<Day> slots(int clinicId, String specialty) {
        List<Day> days = new ArrayList<>();
        LocalDate d = LocalDate.now();
        String[] names = {"Пн", "Вт", "Ср", "Чт", "Пт", "Сб", "Вс"};
        while (days.size() < 3) {
            d = d.plusDays(1);
            if (d.getDayOfWeek() == DayOfWeek.SUNDAY) continue;
            Random rnd = new Random(Objects.hash(clinicId, specialty, d.toString()));
            List<String> times = new ArrayList<>();
            for (LocalTime t = LocalTime.of(9, 0); t.isBefore(LocalTime.of(18, 0)); t = t.plusMinutes(30)) {
                String key = clinicId + "|" + specialty + "|" + d + "|" + t;
                if (rnd.nextDouble() < 0.35 && !booked.contains(key)) times.add(t.toString());
            }
            days.add(new Day(d.toString(), names[d.getDayOfWeek().getValue() - 1] + " " + d.getDayOfMonth() + "." +
                    String.format("%02d", d.getMonthValue()), times));
        }
        return days;
    }

    public Booking book(String userId, int clinicId, String specialty, String date, String time, String name, String phone,
                        String comment) {
        Clinic c = data.clinic(clinicId).orElseThrow(() -> new NoSuchElementException("Клиника не найдена"));
        if (c.isGov()) throw new IllegalArgumentException("Запись в ЦСМ идёт через Sanarip Clinic");
        if (c.service(specialty) == null) throw new IllegalArgumentException("В клинике нет такого специалиста");
        String key = clinicId + "|" + specialty + "|" + date + "|" + time;
        boolean free = slots(clinicId, specialty).stream()
                .anyMatch(day -> day.date().equals(date) && day.times().contains(time));
        if (!free || !booked.add(key)) throw new IllegalStateException("Это время уже заняли, выберите другое");
        Booking b = new Booking("MN-" + bookingSeq.incrementAndGet(), userId, clinicId, c.name(), c.address(), specialty,
                date, time, name, phone, comment == null || comment.isBlank() ? null : comment.strip(), "NEW",
                java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("dd.MM HH:mm")), null);
        bookings.add(b);
        return b;
    }

    public List<Booking> bookings(int clinicId) {
        synchronized (bookings) {
            return bookings.stream().filter(b -> b.clinicId() == clinicId)
                    .sorted(Comparator.comparing(Booking::code).reversed()).toList();
        }
    }

    public List<Booking> bookingsOfUser(String userId) {
        synchronized (bookings) {
            return bookings.stream().filter(b -> b.userId().equals(userId))
                    .sorted(Comparator.comparing(Booking::code).reversed()).toList();
        }
    }

    public List<Booking> allBookings() {
        synchronized (bookings) {
            return List.copyOf(bookings);
        }
    }

    /** Пациент отменяет свою заявку: слот освобождается. */
    public Booking cancel(String userId, String code) {
        Booking b = booking(code).filter(x -> x.userId().equals(userId))
                .orElseThrow(() -> new NoSuchElementException("Заявка не найдена"));
        if (!Set.of("NEW", "CONFIRMED").contains(b.status())) throw new IllegalStateException("Заявка уже закрыта");
        return change(code, "CANCELLED", null);
    }

    public Optional<Booking> booking(String code) {
        synchronized (bookings) {
            return bookings.stream().filter(b -> b.code().equals(code)).findFirst();
        }
    }

    /** Кабинет клиники: подтвердить или отклонить заявку. При отказе слот снова становится свободным. */
    public Booking setStatus(int clinicId, String code, String status, String note) {
        if (!Set.of("CONFIRMED", "DECLINED", "DONE", "NO_SHOW").contains(status)) throw new IllegalArgumentException("Неизвестный статус");
        Booking b = booking(code).filter(x -> x.clinicId() == clinicId)
                .orElseThrow(() -> new NoSuchElementException("Заявка не найдена"));
        if (b.status().equals("CANCELLED") || b.status().equals("DECLINED")) throw new IllegalStateException("Заявка уже закрыта");
        return change(code, status, note);
    }

    private Booking change(String code, String status, String note) {
        synchronized (bookings) {
            for (int i = 0; i < bookings.size(); i++) {
                Booking b = bookings.get(i);
                if (!b.code().equals(code)) continue;
                Booking nb = b.withStatus(status, note == null || note.isBlank() ? null : note.strip());
                bookings.set(i, nb);
                if (status.equals("DECLINED") || status.equals("CANCELLED")) booked.remove(b.clinicId() + "|" + b.specialty() + "|" + b.date() + "|" + b.time());
                return nb;
            }
        }
        throw new NoSuchElementException("Заявка не найдена");
    }
}
