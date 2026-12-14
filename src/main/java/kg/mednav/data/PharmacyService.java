package kg.mednav.data;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Аптеки и заказы лекарств. Пациент собирает корзину и отправляет запрос сразу в несколько аптек;
 * каждая аптека отвечает «всё есть, сумма такая-то» или «нет в наличии»; пациент выбирает одну,
 * остальные запросы закрываются. В прототипе запросы обрабатывает демо-кабинет аптеки.
 */
@Service
public class PharmacyService {
    public static final int MAX_PHARMACIES = 5;
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("dd.MM HH:mm");

    public record Pharmacy(String id, String name, String chain, String city, String address, Double lat, Double lon,
                           String phone, String source) {}

    public record Item(String drugId, String name, int qty, Double price, boolean priceKnown) {}

    /**
     * Запрос в одну аптеку. status: NEW (ждёт ответа), AVAILABLE (всё есть), PARTIAL (есть не всё),
     * UNAVAILABLE, CHOSEN (пациент выбрал эту аптеку), READY (собран), ISSUED (выдан), CANCELLED.
     */
    public record Request(String pharmacyId, String pharmacyName, String pharmacyAddress, String status,
                          Double estimate, Double total, String note, String respondedAt) {
        Request with(String newStatus, Double newTotal, String newNote, String at) {
            return new Request(pharmacyId, pharmacyName, pharmacyAddress, newStatus, estimate, newTotal, newNote, at);
        }
    }

    /** status заказа: OPEN (ждём аптеки), CHOSEN, READY, DONE, CANCELLED. */
    public record Order(String id, String userId, String userName, String phone, String createdAt, List<Item> items,
                        boolean delivery, String address, String comment, List<Request> requests, String status) {
        Order with(List<Request> newRequests, String newStatus) {
            return new Order(id, userId, userName, phone, createdAt, items, delivery, address, comment, newRequests, newStatus);
        }

        public Optional<Request> request(String pharmacyId) {
            return requests.stream().filter(r -> r.pharmacyId().equals(pharmacyId)).findFirst();
        }
    }

    public record CartLine(String drugId, int qty) {}

    public record NewOrder(List<CartLine> items, List<String> pharmacyIds, boolean delivery, String address,
                           String phone, String comment) {}

    private final List<Pharmacy> pharmacies;
    private final DrugService drugs;
    private final List<Order> orders = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger seq = new AtomicInteger(1000);

    public PharmacyService(ObjectMapper mapper, DrugService drugs) {
        this.drugs = drugs;
        try (InputStream in = new ClassPathResource("data/pharmacies.json").getInputStream()) {
            pharmacies = mapper.readValue(in, new TypeReference<>() {});
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public List<Pharmacy> all() {
        return pharmacies;
    }

    public Optional<Pharmacy> pharmacy(String id) {
        return pharmacies.stream().filter(p -> p.id().equals(id)).findFirst();
    }

    /** Цена препарата в аптеке, если она известна из снимка цен. */
    public Optional<Double> price(String drugId, Pharmacy p) {
        return drugs.drug(drugId).flatMap(d -> d.offers().stream()
                .filter(o -> o.pharmacy().equals(p.name()) && o.address().endsWith(p.address()) && o.price() != null)
                .map(DrugService.Offer::price).findFirst());
    }

    public record Quote(Pharmacy pharmacy, double estimate, int knownPrices, int lines, Double distanceKm) {}

    /**
     * Подбор аптек под корзину: оценка суммы (точная цена аптеки, если известна, иначе минимальная по городу),
     * сначала аптеки с известными ценами и ближайшие.
     */
    public List<Quote> quotes(List<CartLine> cart, String city, Double lat, Double lon) {
        List<Quote> out = new ArrayList<>();
        for (Pharmacy p : pharmacies) {
            if (city != null && !city.isBlank() && !city.equals(p.city())) continue;
            double sum = 0;
            int known = 0;
            for (CartLine l : cart) {
                DrugService.Drug d = drugs.drug(l.drugId()).orElse(null);
                if (d == null) continue;
                Optional<Double> pr = price(d.id(), p);
                if (pr.isPresent()) known++;
                sum += pr.orElse(d.minPrice() == null ? 0 : d.minPrice()) * Math.max(1, l.qty());
            }
            Double km = lat == null || p.lat() == null ? null
                    : Math.round(ClinicService.distanceKm(lat, lon, p.lat(), p.lon()) * 10) / 10.0;
            out.add(new Quote(p, Math.round(sum), known, cart.size(), km));
        }
        out.sort(Comparator.comparingInt((Quote q) -> -q.knownPrices())
                .thenComparingDouble(q -> q.distanceKm() == null ? 99 : q.distanceKm()));
        return out;
    }

    public Order create(String userId, String userName, NewOrder r) {
        if (r.items() == null || r.items().isEmpty()) throw new IllegalArgumentException("Корзина пуста");
        if (r.pharmacyIds() == null || r.pharmacyIds().isEmpty()) throw new IllegalArgumentException("Выберите хотя бы одну аптеку");
        if (r.pharmacyIds().size() > MAX_PHARMACIES) throw new IllegalArgumentException("Можно выбрать до " + MAX_PHARMACIES + " аптек");
        if (r.phone() == null || r.phone().replaceAll("\\D", "").length() < 9) throw new IllegalArgumentException("Укажите телефон, аптека перезвонит");
        if (r.delivery() && (r.address() == null || r.address().isBlank())) throw new IllegalArgumentException("Укажите адрес доставки");
        List<Item> items = new ArrayList<>();
        for (CartLine l : r.items()) {
            DrugService.Drug d = drugs.drug(l.drugId()).orElseThrow(() -> new IllegalArgumentException("Нет такого препарата"));
            if (l.qty() < 1 || l.qty() > 10) throw new IllegalArgumentException("Количество: от 1 до 10 упаковок");
            items.add(new Item(d.id(), d.name(), l.qty(), d.minPrice(), false));
        }
        List<Request> reqs = new ArrayList<>();
        for (String pid : new LinkedHashSet<>(r.pharmacyIds())) {
            Pharmacy p = pharmacy(pid).orElseThrow(() -> new IllegalArgumentException("Нет такой аптеки"));
            double est = 0;
            for (Item it : items) est += price(it.drugId(), p).orElse(it.price() == null ? 0 : it.price()) * it.qty();
            reqs.add(new Request(p.id(), p.name(), p.address(), "NEW", (double) Math.round(est), null, null, null));
        }
        Order o = new Order("Z-" + seq.incrementAndGet(), userId, userName, r.phone().strip(),
                LocalDateTime.now().format(TS), items, r.delivery(), r.delivery() ? r.address().strip() : null,
                r.comment() == null ? null : r.comment().strip(), reqs, "OPEN");
        orders.add(o);
        return o;
    }

    public List<Order> ofUser(String userId) {
        synchronized (orders) {
            return orders.stream().filter(o -> o.userId().equals(userId))
                    .sorted(Comparator.comparing(Order::id).reversed()).toList();
        }
    }

    public List<Order> ofPharmacy(String pharmacyId) {
        synchronized (orders) {
            return orders.stream().filter(o -> o.request(pharmacyId).isPresent())
                    .sorted(Comparator.comparing(Order::id).reversed()).toList();
        }
    }

    public List<Order> allOrders() {
        synchronized (orders) {
            return List.copyOf(orders);
        }
    }

    /** Пациент выбирает аптеку из ответивших: остальные запросы закрываются. */
    public Order choose(String userId, String orderId, String pharmacyId) {
        return update(orderId, o -> {
            if (!o.userId().equals(userId)) throw new NoSuchElementException("Заказ не найден");
            Request chosen = o.request(pharmacyId).orElseThrow(() -> new IllegalArgumentException("Этой аптеки нет в заказе"));
            if (!Set.of("AVAILABLE", "PARTIAL").contains(chosen.status()))
                throw new IllegalStateException("Аптека ещё не подтвердила наличие");
            if (!o.status().equals("OPEN")) throw new IllegalStateException("Аптека уже выбрана");
            List<Request> rs = o.requests().stream().map(r -> r.pharmacyId().equals(pharmacyId)
                    ? r.with("CHOSEN", r.total(), r.note(), r.respondedAt())
                    : r.with("CANCELLED", r.total(), r.note(), r.respondedAt())).toList();
            return o.with(rs, "CHOSEN");
        });
    }

    public Order cancel(String userId, String orderId) {
        return update(orderId, o -> {
            if (!o.userId().equals(userId)) throw new NoSuchElementException("Заказ не найден");
            if (Set.of("DONE", "CANCELLED").contains(o.status())) throw new IllegalStateException("Заказ уже закрыт");
            return o.with(o.requests().stream().map(r -> r.with("CANCELLED", r.total(), r.note(), r.respondedAt())).toList(), "CANCELLED");
        });
    }

    /** Ответ аптеки: available = всё есть / есть не всё / нет, total = сумма к оплате. */
    public Order respond(String pharmacyId, String orderId, String answer, Double total, String note) {
        if (!Set.of("AVAILABLE", "PARTIAL", "UNAVAILABLE").contains(answer)) throw new IllegalArgumentException("Неизвестный ответ");
        if (!answer.equals("UNAVAILABLE") && (total == null || total <= 0)) throw new IllegalArgumentException("Укажите сумму заказа");
        return update(orderId, o -> {
            Request r = o.request(pharmacyId).orElseThrow(() -> new NoSuchElementException("Заказ не найден"));
            if (!r.status().equals("NEW") && !Set.of("AVAILABLE", "PARTIAL", "UNAVAILABLE").contains(r.status()))
                throw new IllegalStateException("Заказ уже закрыт");
            if (!o.status().equals("OPEN")) throw new IllegalStateException("Пациент уже выбрал аптеку");
            return replace(o, pharmacyId, r.with(answer, answer.equals("UNAVAILABLE") ? null : total, blankToNull(note), now()), o.status());
        });
    }

    /** Выбранная аптека: заказ собран (READY) и выдан или доставлен (ISSUED). */
    public Order advance(String pharmacyId, String orderId, String status) {
        if (!Set.of("READY", "ISSUED").contains(status)) throw new IllegalArgumentException("Неизвестный статус");
        return update(orderId, o -> {
            Request r = o.request(pharmacyId).orElseThrow(() -> new NoSuchElementException("Заказ не найден"));
            boolean ok = status.equals("READY") ? r.status().equals("CHOSEN") : r.status().equals("READY");
            if (!ok) throw new IllegalStateException("Сначала пациент должен выбрать вашу аптеку");
            return replace(o, pharmacyId, r.with(status, r.total(), r.note(), now()), status.equals("READY") ? "READY" : "DONE");
        });
    }

    private Order replace(Order o, String pharmacyId, Request nr, String status) {
        List<Request> rs = o.requests().stream().map(r -> r.pharmacyId().equals(pharmacyId) ? nr : r).toList();
        return o.with(rs, status);
    }

    private Order update(String orderId, java.util.function.UnaryOperator<Order> f) {
        synchronized (orders) {
            for (int i = 0; i < orders.size(); i++) {
                if (orders.get(i).id().equals(orderId)) {
                    Order n = f.apply(orders.get(i));
                    orders.set(i, n);
                    return n;
                }
            }
        }
        throw new NoSuchElementException("Заказ не найден");
    }

    private static String now() {
        return LocalDateTime.now().format(TS);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
