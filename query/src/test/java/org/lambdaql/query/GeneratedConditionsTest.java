package org.lambdaql.query;

import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.*;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Compares 360 generated conditions with Java: a row is in the result exactly when the lambda returns {@code true} for the
 * entity. The rows have no NULL, because a comparison with NULL follows SQL and not Java.
 *
 * <p>This file is generated. Do not edit the conditions by hand.
 */
@SpringBootTest(classes = RowMeaningTest.Context.class)
@ActiveProfiles("test")
class GeneratedConditionsTest {

    /** Conditions on text run only on H2: the other databases compare text by their collation (case, spaces, order). */
    private static final boolean TEXT = "h2".equals(System.getProperty("lql.db", "h2"));

    @Autowired EntityManagerFactory emf;
    private QueryBuilder qb;
    private final List<Order> rows = new ArrayList<>();
    private final List<String> bad = new ArrayList<>();

    @Test
    void sameRowsAsJava() {
        seed();
        for (Runnable part : List.of(new Part0(), new Part1(), new Part2(), new Part3(), new Part4(), new Part5(), new Part6(), new Part7(), new Part8(), new Part9(), new Part10(), new Part11())) part.run();
        assertEquals("", String.join("\n", bad));
    }

    private void text(int number, SelectQuery.Where<Order> condition) {
        if (TEXT) same(number, condition);
    }

    private void same(int number, SelectQuery.Where<Order> condition) {
        List<Long> java = rows.stream().filter(condition::clause).map(Order::getId).sorted().toList();
        try {
            var query = qb.from(Order.class).where(condition);
            List<Long> db = RowMeaningTest.ids(query.toList());
            if (!java.equals(db)) bad.add(number + ": java " + java + " db " + db + " " + query.toHql().hql());
        } catch (RuntimeException e) {
            bad.add(number + ": " + e);
        }
    }

    /** Writes 100 orders of 8 customers. The seed is fixed, so every run has the same rows. */
    private void seed() {
        RowMeaningTest base = new RowMeaningTest();
        base.emf = emf;
        base.seed();
        qb = base.qb;
        Random random = new Random(7);
        String[] words = {"ab", "a", "b", "Kim", "abx", "zb"};
        List<Customer> customers = new ArrayList<>();
        EntityManager em = emf.createEntityManager();
        em.getTransaction().begin();
        for (String entity : List.of("Payment", "OrderLine", "Order", "Customer")) em.createQuery("delete from " + entity).executeUpdate();
        for (int i = 0; i < 8; i++) {
            Customer customer = new Customer(10 + i, words[random.nextInt(words.length)], null);
            customer.setGrade(random.nextInt(6));
            em.persist(customer);
            customers.add(customer);
        }
        for (int i = 0; i < 100; i++) {
            Order order = RowMeaningTest.order(random.nextInt(13) / 2.0, random.nextInt(6), random.nextInt(6),
                    words[random.nextInt(words.length)], random.nextInt(13) / 2.0, customers.get(random.nextInt(8)));
            order.setTex(random.nextInt(9) / 2f);
            order.setActive(random.nextBoolean());
            order.setKind(random.nextBoolean() ? Order.Kind.RUSH : Order.Kind.NORMAL);
            em.persist(order);
            rows.add(order);
        }
        em.getTransaction().commit();
        em.close();
    }

    /** Conditions 0 to 29. */
    class Part0 implements Runnable {
        @Override
        public void run() {
            int ci = 3;
            long cl = 2L;
            double cd = 2.5;
            Integer bi = 4;
            String cs = "ab", cs2 = "b";
            boolean cb = true;
            Order.Kind ck = Order.Kind.RUSH;
            List<Integer> li = List.of(1, 3, 4), el = List.of();
            List<String> ls = List.of("ab", "Kim");
            text(0, o -> !(((o.getTotal()) + 0 != o.getStatus() && o.getCustomer().getName().isBlank())));
            text(1, o -> ((o.getCustomer().getName().contains("a") || 0.5 > o.getCnt()) || !(o.getCustomer().getName().equals("ab"))));
            same(2, o -> o.isActive() != cb);
            text(3, o -> ((o.getStatus() > bi && o.isActive()) && !(o.getCustomer().getName().equals(o.getDescription()))));
            text(4, o -> (!(o.isActive()) && !(o.getCustomer().getName().equals(cs))));
            text(5, o -> (o.getDescription() + "x").equals(o.getDescription()));
            text(6, o -> (o.getCustomer() == null && (!(o.getDescription().equals(o.getDescription())) || !(o.getDescription().isEmpty()))));
            same(7, o -> (o.getTotal()) + 0 <= 3);
            same(8, o -> !((o.getCnt()) + 0 == bi));
            same(9, o -> (((o.getTex() * 2) - 2) < ((o.getStatus() % 2) * 1) || (!(o.getCustomer().getGrade() == null) && (o.getTex() != cd && o.getStatus() != bi))));
            same(10, o -> ((o.getStatus() < bi || cd == o.getTotal()) || (o.getTex() <= ci && o.isActive() != cb)));
            text(11, o -> ((o.getCustomer().getName() + "x").equals(cs) && (o.getCustomer().getGrade()) + 0 <= ((o.getStatus() - o.getStatus()) + ci)));
            same(12, o -> ((li.contains(o.getCnt()) || li.contains(o.getCnt())) && (o.getCnt()) + 0 < 2.5));
            text(13, o -> (ls.contains(o.getDescription()) && o.getCnt() != null));
            text(14, o -> !((o.getDescription().length() - 3) == cl));
            same(15, o -> o.getKind() == null);
            same(16, o -> !((((o.getCustomer().getGrade()) + 0 == 3 ? o.getTex() : o.getCnt()) < cl && !(o.getTotal() != null))));
            text(17, o -> !(o.getDescription().compareTo("ab") == 0));
            same(18, o -> !(!(o.isActive() != cb)));
            same(19, o -> ((o.getTotal() + bi) - (o.getTex() - cd)) > o.getPrice());
            same(20, o -> ((o.getStatus() - o.getCnt()) + ((long) o.getCnt())) != 1);
            same(21, o -> (o.getStatus() != o.getPrice() || o.isActive() != cb));
            text(22, o -> (((o.getCustomer() == null || ls.contains(o.getDescription())) || (o.getStatus() >= cd && el.contains(o.getCnt()))) || ((cb && o.getDescription().isEmpty()) && o.getCustomer().getName().toUpperCase().compareTo("ab") > 0)));
            same(23, o -> li.contains(o.getCustomer().getGrade()));
            same(24, o -> (o.isActive() != cb && ((o.getStatus() - o.getTotal()) + 2.5) >= 2));
            text(25, o -> ((!(o.getCustomer().getName().contains("a")) && (o.getCustomer().getName().equals(cs) && o.getKind() != ck)) && ((long) o.getCnt()) <= 0.5));
            same(26, o -> ((o.getCustomer().getGrade()) + 0 == ci || o.getTex() > cd));
            text(27, o -> (ls.contains(o.getCustomer().getName()) && (o.getTotal()) + 0 <= cd));
            text(28, o -> (!(o.getCustomer().getName().equals("ab")) ? o.getTex() : o.getPrice()) <= (Math.min(ci, 4) * (o.getDescription().equals(o.getCustomer().getName()) ? o.getStatus() : o.getPrice())));
            same(29, o -> o.getCustomer().getGrade() != null);
        }
    }

    /** Conditions 30 to 59. */
    class Part1 implements Runnable {
        @Override
        public void run() {
            int ci = 3;
            long cl = 2L;
            double cd = 2.5;
            Integer bi = 4;
            String cs = "ab", cs2 = "b";
            boolean cb = true;
            Order.Kind ck = Order.Kind.RUSH;
            List<Integer> li = List.of(1, 3, 4), el = List.of();
            List<String> ls = List.of("ab", "Kim");
            same(30, o -> (!((o.getTotal()) + 0 <= 0.5) && o.getTex() != o.getPrice()));
            text(31, o -> (o.getCustomer().getName().equals("ab") || (o.getCnt()) + 0 != cl));
            same(32, o -> ((double) o.getCnt()) > 1);
            text(33, o -> ((o.getDescription().equals("ab") || o.getDescription().equals(o.getDescription())) || (o.getCustomer().getName().equals(cs) && o.getCustomer() != null)));
            text(34, o -> o.getCustomer().getName().equals(cs));
            text(35, o -> ((o.getCustomer().getName().endsWith(cs2) || (o.getCnt()) + 0 < 3) || (li.contains(o.getCnt()) || el.contains(o.getCnt()))));
            text(36, o -> 0.5 != ((o.getCustomer().getName().equals(cs) ? o.getTex() : o.getTex()) - 2.5));
            text(37, o -> (o.getDescription() == null || !(el.contains(o.getCnt()))));
            same(38, o -> ((o.getPrice() == cd || ((o.getTotal()) + 0 < ci && o.getTex() > o.getCnt())) || ((double) o.getCnt()) == o.getCnt()));
            same(39, o -> (o.getPrice() + bi) <= ci);
            text(40, o -> (o.getDescription().contains(cs2) || o.getCustomer().getName().isEmpty()));
            same(41, o -> ((o.getPrice() + bi) + ci) >= o.getCnt());
            text(42, o -> o.getCustomer().getName().equals(o.getCustomer().getName()));
            text(43, o -> (!(o.getDescription().equals(o.getCustomer().getName())) ? o.getTex() : o.getTotal()) < (Math.min(ci, 4) - cl));
            same(44, o -> !(!(o.isActive())));
            text(45, o -> ((o.getCustomer().getName().isEmpty() || o.getCustomer().getName().compareTo("ab") > 0) || (o.getKind() == ck && o.getDescription().equals(o.getCustomer().getName()))));
            text(46, o -> (1 >= o.getCnt() || o.getCustomer().getName().compareTo("ab") < 0));
            text(47, o -> (((o.getCustomer().getName().isEmpty() || li.contains(o.getCnt())) && o.getCustomer().getName().trim().equals("ab")) && ((o.getCnt()) + 0 <= 2.5 && (2.5 > o.getCustomer().getGrade() || o.getPrice() == bi))));
            same(48, o -> !(!((ci > 2 || o.getPrice() != 1))));
            text(49, o -> !(o.getDescription().equals(o.getCustomer().getName())));
            same(50, o -> (o.getKind() == ck || (o.isActive() != cb || o.getKind() == ck)));
            same(51, o -> (o.getPrice() >= 0.5 || (o.getCnt()) + 0 != 2));
            text(52, o -> o.getDescription().startsWith("a"));
            text(53, o -> o.getDescription().toUpperCase().equals(cs));
            same(54, o -> !((o.getCustomer().getGrade()) + 0 < 1));
            text(55, o -> (((cb && 2.5 >= o.getCnt()) || o.getDescription().startsWith(cs2)) && !(!((o.getTotal()) + 0 != 2))));
            same(56, o -> ((el.contains(o.getCnt()) && o.getKind() == ck) && o.getTex() != bi));
            text(57, o -> (o.getCustomer().getName().isBlank() && o.getCustomer().getGrade() != null));
            text(58, o -> (o.getDescription().equals(cs) || (o.getCustomer().getGrade()) + 0 >= o.getCustomer().getGrade()));
            text(59, o -> !(((o.isActive() || o.getCustomer().getName().compareTo("ab") < 0) && (o.getKind() != ck && (o.getCustomer().getGrade()) + 0 != o.getTex()))));
        }
    }

    /** Conditions 60 to 89. */
    class Part2 implements Runnable {
        @Override
        public void run() {
            int ci = 3;
            long cl = 2L;
            double cd = 2.5;
            Integer bi = 4;
            String cs = "ab", cs2 = "b";
            boolean cb = true;
            Order.Kind ck = Order.Kind.RUSH;
            List<Integer> li = List.of(1, 3, 4), el = List.of();
            List<String> ls = List.of("ab", "Kim");
            same(60, o -> 0.5 >= o.getTex());
            text(61, o -> (o.getStatus() >= 0.5 || !((o.getCustomer().getName().isBlank() || o.getDescription().compareTo("ab") == 0))));
            same(62, o -> !(((o.getCustomer().getGrade()) + 0 <= bi ? o.getTex() : o.getTex()) != 1));
            text(63, o -> ((o.getCustomer().getName().isBlank() || ci > 2) && (((o.getTotal()) + 0 > o.getCustomer().getGrade() || (o.getCnt()) + 0 >= cl) || (o.getDescription().isEmpty() || cb))));
            text(64, o -> (((bi) + 0 > o.getCnt() || o.getDescription().compareTo("ab") <= 0) || !(2.5 > o.getCustomer().getGrade())));
            text(65, o -> ((((o.getCustomer().getGrade()) + 0 == 2 && o.isActive() != cb) || (o.getCustomer().getName().isBlank() || o.getCustomer().getName().compareTo("ab") > 0)) || (o.getKind() != null || (o.getDescription().equals(cs) ? o.getStatus() : o.getPrice()) == (o.getCnt() - cd))));
            same(66, o -> (!((o.getTotal()) + 0 >= o.getStatus()) && !((o.getCustomer().getGrade()) + 0 != 3)));
            same(67, o -> (o.getPrice() <= cl && cb));
            text(68, o -> o.getCustomer().getName().isEmpty());
            text(69, o -> (o.getCustomer().getName().equals(o.getDescription()) && (o.getCnt()) + 0 <= o.getStatus()));
            text(70, o -> ((li.contains(o.getCustomer().getGrade()) || o.getCustomer().getName().startsWith(cs2)) || ((o.getCustomer().getGrade()) + 0 <= cl || o.getKind() == ck)));
            same(71, o -> (o.getTex() + o.getStatus()) >= 1);
            text(72, o -> ((!(o.getDescription().compareTo("ab") < 0) && (ci > o.getTotal() && (o.getTotal()) + 0 >= o.getTex())) || -o.getPrice() > o.getCnt()));
            same(73, o -> !(o.isActive() == cb));
            text(74, o -> ((o.getCustomer().getName().contains(cs2) || o.getDescription().equals(cs)) || (o.getDescription().contains(cs2) && o.getTex() < o.getPrice())));
            same(75, o -> (!(((o.getCustomer().getGrade()) + 0 == 2 && (o.getCustomer().getGrade()) + 0 <= o.getTotal())) || ((o.getStatus() == ci ? o.getTex() : o.getTotal()) <= cl && el.contains(o.getCnt()))));
            text(76, o -> (!(o.getCustomer().getName().startsWith("a")) && (ls.contains(o.getDescription()) && (o.getCustomer().getGrade()) + 0 <= bi)));
            text(77, o -> !((!(o.getStatus() != 2.5) && o.getCustomer().getName().isBlank())));
            same(78, o -> o.getKind() != ck);
            text(79, o -> !((o.getCustomer().getName().equals("ab") || o.getCustomer().getName().equals("ab"))));
            same(80, o -> !((o.getTotal()) + 0 < cd));
            text(81, o -> (!(o.getDescription().isBlank()) || !((o.getTex() < 0.5 || o.getCnt() == null))));
            text(82, o -> ((o.getDescription().equals("ab") && cb) && (o.getDescription().compareTo("ab") > 0 && o.getCustomer().getName().equals(o.getDescription()))));
            text(83, o -> (!(o.getDescription().equals("ab")) && (o.getDescription() == null && (o.getTotal()) + 0 == o.getCnt())));
            text(84, o -> (o.getKind() == ck || o.getCustomer().getName().equals(o.getCustomer().getName())));
            same(85, o -> o.getStatus() == cl);
            same(86, o -> !(((o.getPrice() < 2 || o.getTex() != ci) && cb)));
            same(87, o -> (!(o.getCnt() != null) && ((o.getCnt()) + 0 == o.getStatus() && o.isActive() != cb)));
            text(88, o -> o.getDescription().equals(cs));
            text(89, o -> (o.getCustomer().getName().equals(cs) && el.contains(o.getCnt())));
        }
    }

    /** Conditions 90 to 119. */
    class Part3 implements Runnable {
        @Override
        public void run() {
            int ci = 3;
            long cl = 2L;
            double cd = 2.5;
            Integer bi = 4;
            String cs = "ab", cs2 = "b";
            boolean cb = true;
            Order.Kind ck = Order.Kind.RUSH;
            List<Integer> li = List.of(1, 3, 4), el = List.of();
            List<String> ls = List.of("ab", "Kim");
            same(90, o -> o.getCustomer().getGrade() == null);
            same(91, o -> (ci > 2 || o.isActive() != cb));
            text(92, o -> ((o.getCustomer().getName().isEmpty() && o.getDescription().equals(o.getCustomer().getName())) && (o.getPrice() > o.getStatus() && o.getDescription().startsWith(cs2))));
            same(93, o -> (!(o.getKind() != ck) && (o.getPrice() != 0.5 || o.getStatus() != 0.5)));
            text(94, o -> (ls.contains(o.getCustomer().getName()) || ci > 2));
            same(95, o -> ((o.getTotal() * 2.5) + 3) >= (o.getCnt() * cl));
            same(96, o -> ((long) o.getCustomer().getGrade()) <= bi);
            same(97, o -> !(((o.getTotal()) + 0 >= o.getPrice() || (o.getCnt()) + 0 > cl)));
            text(98, o -> (el.contains(o.getCnt()) || o.getCustomer().getName().compareTo("ab") >= 0));
            text(99, o -> (!(!((o.getTotal()) + 0 < ci)) || ((o.getTex() == 2.5 ? o.getTotal() : o.getTex()) == 2.5 || (ci > 2 || o.getDescription().equals(o.getCustomer().getName())))));
            text(100, o -> o.getCustomer().getName().compareTo("ab") >= 0);
            text(101, o -> !(o.getCustomer().getName().isEmpty()));
            text(102, o -> !(ls.contains(o.getDescription())));
            text(103, o -> (ls.contains(o.getCustomer().getName()) && Math.max(ci, 4) < 3));
            same(104, o -> o.isActive());
            text(105, o -> !(o.getDescription().compareTo("ab") != 0));
            same(106, o -> (el.contains(o.getCnt()) && o.getPrice() > ci));
            text(107, o -> ((bi) + 0 == o.getCustomer().getGrade() && o.getDescription().equals(o.getCustomer().getName())));
            text(108, o -> (o.getDescription() == null || o.isActive()));
            same(109, o -> (!(o.getStatus() != 2.5) ? o.getTex() : o.getTex()) > -o.getCnt());
            same(110, o -> (o.getKind() != ck || o.getStatus() != o.getTotal()));
            text(111, o -> ((2 < o.getCnt() || o.getKind() == ck) && (o.getDescription().compareTo("ab") != 0 || o.getDescription().compareTo("ab") <= 0)));
            same(112, o -> ((o.isActive() != cb || (o.getCnt()) + 0 != o.getCnt()) || (o.getTex() <= o.getCnt() && (o.getTotal()) + 0 >= 3)));
            text(113, o -> o.getDescription().toUpperCase().equals("ab"));
            same(114, o -> ((o.getTotal() + o.getPrice()) - cd) != ((o.getCnt() - o.getCustomer().getGrade()) >= 1 ? o.getStatus() : o.getCustomer().getGrade()));
            same(115, o -> ((o.getTotal() + o.getCustomer().getGrade()) - o.getTex()) < 1);
            text(116, o -> (o.getDescription().equals(cs) || o.getDescription().startsWith(cs2)));
            same(117, o -> (((double) o.getStatus()) + 2) != cd);
            same(118, o -> !(o.getPrice() == o.getCnt()));
            same(119, o -> (o.getCnt()) + 0 != (o.getCustomer().getGrade() + bi));
        }
    }

    /** Conditions 120 to 149. */
    class Part4 implements Runnable {
        @Override
        public void run() {
            int ci = 3;
            long cl = 2L;
            double cd = 2.5;
            Integer bi = 4;
            String cs = "ab", cs2 = "b";
            boolean cb = true;
            Order.Kind ck = Order.Kind.RUSH;
            List<Integer> li = List.of(1, 3, 4), el = List.of();
            List<String> ls = List.of("ab", "Kim");
            text(120, o -> ((o.getDescription().compareTo("ab") != 0 && o.getTotal() != null) ? o.getTex() : o.getTex()) != ci);
            text(121, o -> (ls.contains(o.getDescription()) && li.contains(o.getCustomer().getGrade())));
            same(122, o -> ((o.getCustomer().getGrade()) + 0 >= 2 || o.getKind() == ck));
            text(123, o -> (((o.getKind() == ck && o.getCustomer().getName().equals("ab")) && (o.getCustomer().getName().endsWith(cs2) && o.getCustomer() == null)) || ((li.contains(o.getCnt()) || o.getDescription().startsWith("a")) && (o.getCnt()) + 0 != ci)));
            text(124, o -> (o.getDescription() == null || (o.getDescription().isBlank() || 3 <= o.getTotal())));
            text(125, o -> !((((o.getCustomer().getGrade()) + 0 <= bi && o.getDescription().equals("ab")) || o.getCustomer().getName().toUpperCase().equals("ab"))));
            text(126, o -> (o.getTex() == cl || o.getDescription().compareTo("ab") == 0));
            text(127, o -> ((o.getDescription().equals(cs) && o.getCustomer().getName().contains(cs2)) || (o.getCnt() != null || o.getCustomer().getName().isEmpty())));
            same(128, o -> o.getPrice() == bi);
            same(129, o -> (cl != o.getCnt() || (o.getCustomer().getGrade()) + 0 >= 2.5));
            text(130, o -> (((o.getCustomer().getName().compareTo("ab") > 0 || o.getDescription().equals("ab")) && ((o.getTotal()) + 0 != bi && (o.getCustomer().getGrade()) + 0 <= 2)) || (!(cl < o.getPrice()) || o.getCustomer().getName().substring(0, 1).equals(o.getDescription()))));
            text(131, o -> (((o.getDescription().endsWith(cs2) || o.getCustomer().getName().equals(cs)) || o.getKind() == ck) || (((o.getCustomer().getGrade()) + 0 < 1 && cl <= o.getCustomer().getGrade()) && (ci > 2 && ls.contains(o.getDescription())))));
            text(132, o -> !(o.getDescription().compareTo("ab") <= 0));
            text(133, o -> o.getDescription().toUpperCase().endsWith(cs2));
            text(134, o -> (o.getDescription() == null && li.contains(o.getCustomer().getGrade())));
            same(135, o -> (ci >= (o.getCnt() - o.getStatus()) && li.contains(o.getCustomer().getGrade())));
            text(136, o -> o.getCustomer().getName().isBlank());
            text(137, o -> ((o.getCustomer().getName().equals(o.getDescription()) && ls.contains(o.getCustomer().getName())) ? o.getCustomer().getGrade() : o.getCustomer().getGrade()) == ((o.getTex() - o.getCustomer().getGrade()) - 3));
            same(138, o -> ((cl == o.getStatus() || o.getTex() != o.getTotal()) && (o.getCnt() != null && (o.getCnt()) + 0 != 1)));
            text(139, o -> (o.getCustomer().getName().compareTo("ab") < 0 && o.getCustomer().getName().contains("a")));
            same(140, o -> ((o.getKind() != ck && o.getPrice() > o.getTex()) || ((o.getTotal()) + 0 == 2.5 && li.contains(o.getCustomer().getGrade()))));
            text(141, o -> ((o.getCnt()) + 0 <= o.getTotal() && o.getCustomer().getName().equals(cs)));
            same(142, o -> (!(cd <= o.getCnt()) || ((o.getTotal()) + 0 != o.getPrice() && cl <= o.getCustomer().getGrade())));
            same(143, o -> !(o.getTex() != 2.5));
            text(144, o -> !((o.getKind() != null || o.getCustomer().getName().compareTo("ab") < 0)));
            text(145, o -> (o.getKind() != ck || o.getDescription().startsWith(cs2)));
            same(146, o -> !(o.getStatus() < cd));
            text(147, o -> !((!((o.getCnt()) + 0 > o.getTotal()) || !(o.getDescription().contains("a")))));
            text(148, o -> ((o.getCustomer().getName() + "x").equals("ab") || ((o.getCustomer().getName().compareTo("ab") <= 0 && o.getCustomer().getName().compareTo("ab") != 0) && (o.getCnt() == null || li.contains(o.getCnt())))));
            same(149, o -> ((o.getTotal()) + 0 > 2 || o.getPrice() >= o.getPrice()));
        }
    }

    /** Conditions 150 to 179. */
    class Part5 implements Runnable {
        @Override
        public void run() {
            int ci = 3;
            long cl = 2L;
            double cd = 2.5;
            Integer bi = 4;
            String cs = "ab", cs2 = "b";
            boolean cb = true;
            Order.Kind ck = Order.Kind.RUSH;
            List<Integer> li = List.of(1, 3, 4), el = List.of();
            List<String> ls = List.of("ab", "Kim");
            text(150, o -> (o.getCustomer().getName() + "x").endsWith("a"));
            text(151, o -> ((!(el.contains(o.getCnt())) && !(o.getPrice() < o.getCnt())) && (((o.getCustomer().getGrade()) + 0 == 0.5 && ls.contains(o.getDescription())) || (ci > 2 || (bi) + 0 <= o.getCnt()))));
            same(152, o -> !(!((o.isActive() && o.getPrice() <= o.getCustomer().getGrade()))));
            text(153, o -> ((o.getPrice() > 0.5 || (o.getCnt()) + 0 >= o.getStatus()) && o.getCustomer().getName().length() == cl));
            text(154, o -> (((o.getCustomer().getName().endsWith(cs2) && o.getPrice() >= o.getPrice()) && (ls.contains(o.getDescription()) || o.getTex() > o.getCnt())) || ci > 2));
            text(155, o -> (!((o.getDescription().isBlank() || el.contains(o.getCnt()))) && o.getStatus() >= cl));
            text(156, o -> (o.getDescription().equals(o.getDescription()) && o.getKind() != ck));
            same(157, o -> (cd > o.getTex() && cb));
            text(158, o -> ((o.getDescription().equals(o.getDescription()) || o.getCustomer().getName().isEmpty()) && (o.getTex() > 0.5 || (o.getCustomer().getGrade()) + 0 >= 0.5)));
            text(159, o -> o.getDescription().length() == bi);
            text(160, o -> ((o.getDescription().compareTo("ab") == 0 && o.getDescription().startsWith("a")) && cb));
            same(161, o -> (el.contains(o.getCnt()) ? o.getCnt() : o.getTotal()) < (o.getPrice() + o.getCnt()));
            same(162, o -> (o.getStatus() * 0.5) == 2.5);
            same(163, o -> !(((o.isActive() == cb || o.getKind() == ck) || (cl <= o.getTotal() && o.isActive()))));
            text(164, o -> ((o.getStatus() == o.getCustomer().getGrade() || el.contains(o.getCnt())) && (o.getCustomer().getName().compareTo("ab") >= 0 || o.getTotal() == null)));
            text(165, o -> (o.getDescription() == null && cb));
            same(166, o -> el.contains(o.getCnt()));
            same(167, o -> (((o.getCnt()) + 0 < o.getPrice() || li.contains(o.getCnt())) || !(o.getStatus() >= bi)));
            text(168, o -> (o.getDescription().equals(o.getCustomer().getName()) || o.isActive() == cb));
            text(169, o -> (((o.getCustomer().getGrade() + o.getPrice()) != cl && (o.getDescription().isBlank() || (o.getCustomer().getGrade()) + 0 > cd)) && !((o.getCustomer().getName().isBlank() || (o.getTotal()) + 0 < 2))));
            text(170, o -> (!((o.getKind() == ck && o.getCustomer().getName().compareTo("ab") != 0)) && (o.getDescription().toUpperCase().equals(o.getDescription()) && (o.getPrice() > o.getCustomer().getGrade() || ls.contains(o.getCustomer().getName())))));
            text(171, o -> (o.getKind() == ck || o.getCustomer().getName().equals(cs)));
            text(172, o -> (o.getStatus() <= ci && o.getDescription().equals("ab")));
            same(173, o -> ((el.contains(o.getCnt()) && o.isActive() == cb) || (o.getTotal() * 2.5) >= bi));
            same(174, o -> !(((o.getKind() != ck || el.contains(o.getCnt())) || !(o.isActive()))));
            text(175, o -> !((o.isActive() == cb || o.getDescription().equals(cs))));
            same(176, o -> ((o.getStatus() >= ci && o.getPrice() >= 1) || o.getKind() == ck));
            text(177, o -> (o.getCustomer().getName().toUpperCase().equals("ab") && (o.getCustomer().getName().isBlank() || o.getPrice() != 2.5)));
            text(178, o -> (!(o.getCustomer().getName().isEmpty()) && !(o.getDescription().compareTo("ab") > 0)));
            text(179, o -> ((o.getCnt() != null && (o.getTotal()) + 0 == o.getTex()) || o.getCustomer().getName().toUpperCase().equals(o.getDescription())));
        }
    }

    /** Conditions 180 to 209. */
    class Part6 implements Runnable {
        @Override
        public void run() {
            int ci = 3;
            long cl = 2L;
            double cd = 2.5;
            Integer bi = 4;
            String cs = "ab", cs2 = "b";
            boolean cb = true;
            Order.Kind ck = Order.Kind.RUSH;
            List<Integer> li = List.of(1, 3, 4), el = List.of();
            List<String> ls = List.of("ab", "Kim");
            text(180, o -> ((o.getCustomer().getName().equals(o.getDescription()) || (o.getCnt()) + 0 <= ci) || o.getCustomer().getName().equals(cs)));
            same(181, o -> -o.getPrice() != ci);
            same(182, o -> (o.getPrice() < 2.5 || (o.getCustomer().getGrade()) + 0 < o.getCustomer().getGrade()));
            same(183, o -> !(!(!((o.getCnt()) + 0 <= o.getPrice()))));
            same(184, o -> (((o.getTotal()) + 0 == 2 && o.getStatus() < cd) && (o.getPrice() > cl || (o.getTotal()) + 0 <= 2.5)));
            same(185, o -> ((double) o.getCustomer().getGrade()) >= o.getStatus());
            text(186, o -> (!((o.getCustomer().getGrade()) + 0 <= o.getCnt()) || o.getDescription().isBlank()));
            text(187, o -> ((el.contains(o.getCnt()) && ci != o.getCustomer().getGrade()) || (o.getKind() == ck && o.getDescription().equals("ab"))));
            text(188, o -> (!(ls.contains(o.getCustomer().getName())) || !(o.getCustomer().getName().startsWith("a"))));
            text(189, o -> !(o.getCustomer().getName().toUpperCase().equals(o.getDescription())));
            text(190, o -> (o.getCustomer().getName().equals(cs) || cl >= o.getCnt()));
            same(191, o -> -o.getTotal() > cd);
            text(192, o -> (o.getDescription().startsWith("a") && ci > 2));
            same(193, o -> (-o.getCustomer().getGrade() > 1 && ((o.isActive() != cb && cd == o.getCustomer().getGrade()) || o.getKind() != ck)));
            text(194, o -> !((o.getDescription().equals(o.getCustomer().getName()) || o.getStatus() == o.getCustomer().getGrade())));
            text(195, o -> !((!(o.getCustomer().getName().compareTo("ab") < 0) || (o.getCustomer().getName().equals(o.getCustomer().getName()) || o.getCustomer().getName().equals(cs)))));
            text(196, o -> ((el.contains(o.getCnt()) || (o.getPrice() <= o.getTotal() || o.getCustomer().getName().isEmpty())) && !((o.getDescription().equals("ab") || o.getCustomer() != null))));
            text(197, o -> (o.getDescription().contains("a") || o.isActive() != cb));
            text(198, o -> ((o.getKind() != ck || o.getKind() == ck) || (el.contains(o.getCnt()) && o.getCustomer().getName().startsWith("a"))));
            same(199, o -> !((o.getCnt()) + 0 <= cd));
            text(200, o -> (!(o.getCustomer().getName().compareTo("ab") > 0) && (li.contains(o.getCnt()) || o.getStatus() < 3)));
            same(201, o -> (!((o.getKind() == ck || o.getKind() == null)) && 2 != o.getCnt()));
            same(202, o -> (!(!(cd >= o.getPrice())) || (Math.min(ci, 4) >= 2.5 && !((o.getCustomer().getGrade()) + 0 == 2.5))));
            same(203, o -> ((0.5 == o.getTex() && o.getCustomer().getGrade() == null) || !((o.getTotal()) + 0 == o.getCnt())));
            text(204, o -> o.getDescription().length() != ((double) o.getCustomer().getGrade()));
            text(205, o -> (ci >= o.getTex() && o.getCustomer().getName().compareTo("ab") >= 0));
            same(206, o -> !(!(!(o.isActive() == cb))));
            same(207, o -> (o.getPrice() != 3 || o.getCnt() != null));
            same(208, o -> !((ci > 2 && (o.getTotal()) + 0 < 2)));
            same(209, o -> (o.getCustomer().getGrade() == null || (o.getTotal()) + 0 < cl));
        }
    }

    /** Conditions 210 to 239. */
    class Part7 implements Runnable {
        @Override
        public void run() {
            int ci = 3;
            long cl = 2L;
            double cd = 2.5;
            Integer bi = 4;
            String cs = "ab", cs2 = "b";
            boolean cb = true;
            Order.Kind ck = Order.Kind.RUSH;
            List<Integer> li = List.of(1, 3, 4), el = List.of();
            List<String> ls = List.of("ab", "Kim");
            text(210, o -> ((!((o.getCustomer().getGrade()) + 0 < cl) || (o.getPrice() + o.getCnt()) < 0.5) && ((li.contains(o.getCustomer().getGrade()) && o.getStatus() < o.getStatus()) && ((o.getTotal()) + 0 <= o.getCnt() && o.getCustomer().getName().equals("ab")))));
            same(211, o -> !((o.getTex() <= ci || o.getKind() == null)));
            text(212, o -> !(!(ls.contains(o.getDescription()))));
            text(213, o -> (o.getCustomer().getName().endsWith(cs2) || (o.getTotal()) + 0 >= 0.5));
            same(214, o -> !(((o.getCustomer().getGrade()) + 0 >= cl && o.getStatus() != cl)));
            text(215, o -> (o.getTotal() == null || (o.getTex() != o.getPrice() || o.getDescription().isBlank())));
            text(216, o -> (o.getCustomer().getName().equals(o.getDescription()) || o.isActive() == cb));
            text(217, o -> o.getDescription().equals(o.getDescription()));
            text(218, o -> ((o.getTex() > 3 || 2 < o.getCustomer().getGrade()) || ((o.getCnt()) + 0 > 2 && o.getDescription().equals(o.getCustomer().getName()))));
            text(219, o -> (o.getTotal() != null || !(o.getCustomer().getName().equals("ab"))));
            text(220, o -> !((o.getDescription().equals(cs) || o.getPrice() != cl)));
            same(221, o -> (li.contains(o.getCnt()) && 1 < o.getCnt()));
            text(222, o -> ((o.getDescription().contains(cs2) || o.getDescription() != null) || !(li.contains(o.getCustomer().getGrade()))));
            text(223, o -> !((o.getDescription().startsWith(cs2) || (o.getCustomer().getGrade()) + 0 == ci)));
            text(224, o -> ((cb && o.getCustomer().getName().length() >= 2.5) && ((ci > 2 || o.getKind() == ck) && (o.isActive() == cb || o.getCustomer().getGrade() != null))));
            text(225, o -> (!((o.getTotal()) + 0 != o.getCustomer().getGrade()) && (o.getCustomer().getName().equals("ab") || o.getTex() != 1)));
            text(226, o -> (o.getCustomer().getName().compareTo("ab") >= 0 && (o.getCnt()) + 0 >= ci));
            text(227, o -> (o.getPrice() < 2 && o.getDescription().equals(cs)));
            text(228, o -> ((o.getCustomer().getName().contains("a") && o.getTex() <= bi) && (o.getTex() == 1 && li.contains(o.getCnt()))));
            text(229, o -> ((o.getDescription() != null || !(o.getStatus() != 2)) && o.isActive() == cb));
            text(230, o -> o.getDescription().equals(o.getCustomer().getName()));
            text(231, o -> (o.isActive() != cb && o.getCustomer().getName().startsWith("a")));
            text(232, o -> o.getDescription().endsWith(cs2));
            same(233, o -> !((bi) + 0 <= o.getCnt()));
            text(234, o -> (((o.getTotal()) + 0 == 2.5 || o.getKind() != ck) || (o.getDescription().startsWith("a") && (o.getCustomer().getGrade()) + 0 <= o.getStatus())));
            same(235, o -> !((o.getTex() != 3 || (o.getCustomer().getGrade()) + 0 <= o.getCnt())));
            same(236, o -> (el.contains(o.getCnt()) || li.contains(o.getCustomer().getGrade())));
            text(237, o -> !(o.getDescription().equals(o.getDescription())));
            text(238, o -> (((o.getCustomer().getName().startsWith(cs2) || cb) && 3 < (o.getCnt() + o.getTotal())) && o.getCustomer().getGrade() != null));
            text(239, o -> ((o.getCustomer().getName().equals("ab") || o.getTex() != 0.5) && !(o.getDescription().endsWith("a"))));
        }
    }

    /** Conditions 240 to 269. */
    class Part8 implements Runnable {
        @Override
        public void run() {
            int ci = 3;
            long cl = 2L;
            double cd = 2.5;
            Integer bi = 4;
            String cs = "ab", cs2 = "b";
            boolean cb = true;
            Order.Kind ck = Order.Kind.RUSH;
            List<Integer> li = List.of(1, 3, 4), el = List.of();
            List<String> ls = List.of("ab", "Kim");
            same(240, o -> !((o.getTotal() + cl) <= cl));
            text(241, o -> (((o.getTex() < 0.5 || o.getKind() != ck) || ((o.getCnt()) + 0 <= 2.5 && (o.getCustomer().getGrade()) + 0 < o.getStatus())) && (!((o.getCustomer().getGrade()) + 0 != 2) || (o.getCnt() == null || o.getCustomer().getName().contains(cs2)))));
            same(242, o -> !((o.getTex() > o.getCnt() || o.getCustomer() != null)));
            text(243, o -> (!(o.getDescription().compareTo("ab") >= 0) || (li.contains(o.getCustomer().getGrade()) && o.getCustomer().getName().compareTo("ab") < 0)));
            same(244, o -> (o.getStatus() + 0.5) < (o.getCnt() % 2));
            text(245, o -> !(!(o.getDescription().compareTo("ab") > 0)));
            same(246, o -> o.getKind() == ck);
            same(247, o -> (!((o.getTex() == 3 && o.getKind() != null)) && o.getKind() != null));
            same(248, o -> (o.getCnt() != null && (cb || o.getTotal() != null)));
            text(249, o -> !((o.getDescription().equals(cs) && o.getPrice() != o.getTotal())));
            same(250, o -> (o.getStatus() != bi || el.contains(o.getCnt())));
            text(251, o -> ((li.contains(o.getCnt()) && o.getDescription().equals("ab")) || (o.getStatus() + 3) >= (o.getCnt() * o.getTotal())));
            text(252, o -> !((o.getDescription().contains(cs2) && (o.getTotal()) + 0 < o.getStatus())));
            text(253, o -> !(((o.getCustomer().getGrade()) + 0 <= 0.5 || o.getDescription().contains(cs2))));
            same(254, o -> (o.isActive() != cb || o.getTex() <= o.getCnt()));
            text(255, o -> ((ci > 2 && o.getTex() <= 0.5) && (o.getDescription() + "x").compareTo("ab") >= 0));
            same(256, o -> (o.isActive() != cb || o.getPrice() == cl));
            text(257, o -> (o.getDescription() + "x").contains("a"));
            same(258, o -> !(((bi) + 0 == o.getStatus() || o.getStatus() <= 0.5)));
            text(259, o -> (ls.contains(o.getDescription()) && el.contains(o.getCnt())));
            text(260, o -> !(o.getDescription().equals(cs)));
            same(261, o -> !(((bi) + 0 != o.getStatus() || o.getKind() != ck)));
            text(262, o -> ls.contains(o.getCustomer().getName()));
            text(263, o -> (o.getCustomer().getName().equals(o.getCustomer().getName()) || el.contains(o.getCnt())));
            text(264, o -> o.getCustomer().getName().equals(o.getDescription()));
            text(265, o -> !(!(!(o.getDescription().isEmpty()))));
            same(266, o -> (o.getCustomer().getGrade() - 2) == bi);
            text(267, o -> (((o.getCnt()) + 0 != 2.5 && o.isActive()) || (o.getDescription().equals(o.getDescription()) || o.getTex() < o.getPrice())));
            text(268, o -> ((o.getDescription().equals("ab") || o.isActive() == cb) || (o.getTex() != 0.5 || (o.getCnt()) + 0 != o.getStatus())));
            text(269, o -> (((o.getPrice() == 1 && el.contains(o.getCnt())) && o.getCustomer().getName().compareTo("ab") < 0) && ((1 > o.getPrice() && o.getKind() == ck) && (2 < o.getCustomer().getGrade() && (o.getTotal()) + 0 == 2.5))));
        }
    }

    /** Conditions 270 to 299. */
    class Part9 implements Runnable {
        @Override
        public void run() {
            int ci = 3;
            long cl = 2L;
            double cd = 2.5;
            Integer bi = 4;
            String cs = "ab", cs2 = "b";
            boolean cb = true;
            Order.Kind ck = Order.Kind.RUSH;
            List<Integer> li = List.of(1, 3, 4), el = List.of();
            List<String> ls = List.of("ab", "Kim");
            same(270, o -> (o.getCustomer() == null && (o.getTotal()) + 0 > cl));
            text(271, o -> ((o.getDescription().endsWith(cs2) && o.getPrice() <= 0.5) && (o.getDescription().compareTo("ab") <= 0 || o.getCustomer().getName().equals(o.getCustomer().getName()))));
            text(272, o -> (o.getPrice() <= -o.getPrice() || o.getDescription().isBlank()));
            text(273, o -> ((o.getCustomer().getName().equals(o.getDescription()) || o.getStatus() == cd) || (o.getTotal() != null && o.getDescription().endsWith("a"))));
            same(274, o -> (!((o.getTex() <= 2 && o.getTotal() != null)) || (!(cd <= o.getTex()) || ((o.getCnt()) + 0 <= o.getCustomer().getGrade() || (o.getCustomer().getGrade()) + 0 <= o.getPrice()))));
            text(275, o -> ls.contains(o.getDescription()));
            same(276, o -> (-o.getTex() + (o.getPrice() >= ci ? o.getTotal() : o.getCustomer().getGrade())) >= 0.5);
            text(277, o -> ((o.getDescription().equals(cs) || (o.getCnt()) + 0 < cl) && (o.getTex() > 3 || o.isActive())));
            text(278, o -> ((ls.contains(o.getDescription()) && ci >= o.getCnt()) && !((o.getTotal()) + 0 == o.getPrice())));
            text(279, o -> (el.contains(o.getCnt()) || ls.contains(o.getDescription())));
            text(280, o -> !(ls.contains(o.getCustomer().getName())));
            same(281, o -> !((el.contains(o.getCnt()) || (o.getCustomer().getGrade()) + 0 == 0.5)));
            text(282, o -> (!(o.getDescription().equals(cs)) && !(el.contains(o.getCnt()))));
            text(283, o -> ((o.getCustomer().getGrade()) + 0 != 1 && o.getDescription().isEmpty()));
            same(284, o -> (o.isActive() && o.getStatus() > 3));
            text(285, o -> (((o.getStatus() > 2 || o.getStatus() == ci) && (o.getPrice() < o.getCnt() && o.getDescription().equals(cs))) && ((o.getCustomer().getName() + "x").endsWith("a") && !(o.getCustomer().getName().equals(o.getDescription())))));
            text(286, o -> (!(o.getStatus() == o.getTotal()) && (o.getCustomer().getName().equals(o.getDescription()) && o.getTex() < cl)));
            text(287, o -> !(o.getCustomer().getName().equals(o.getCustomer().getName())));
            text(288, o -> !((!((o.getTotal()) + 0 > ci) && (cd > o.getTotal() || o.getDescription().compareTo("ab") > 0))));
            text(289, o -> (o.getDescription().equals(o.getDescription()) || 3 == o.getCustomer().getGrade()));
            text(290, o -> !(!((o.getCustomer().getGrade() == null && o.getDescription().equals(o.getCustomer().getName())))));
            text(291, o -> ((o.getCustomer().getGrade() % 2) == (o.getCustomer().getName().isEmpty() ? o.getTotal() : o.getTex()) || (o.getCustomer() != null || o.getCustomer().getName().isEmpty())));
            same(292, o -> !(el.contains(o.getCnt())));
            text(293, o -> (!(!(o.getStatus() == 2)) && o.getCustomer().getName().isBlank()));
            text(294, o -> (o.getCustomer().getName().equals("ab") && (o.getCnt()) + 0 > 1));
            same(295, o -> !(o.getCnt() == null));
            text(296, o -> ((ci > 2 && (o.getCnt()) + 0 < o.getCnt()) || !(o.getCustomer().getName().compareTo("ab") > 0)));
            same(297, o -> !(((o.getCustomer().getGrade()) + 0 <= 1 && o.getCnt() != null)));
            same(298, o -> o.getCnt() == null);
            same(299, o -> ((1 != o.getStatus() || 0.5 <= o.getStatus()) && !(o.getTex() > o.getPrice())));
        }
    }

    /** Conditions 300 to 329. */
    class Part10 implements Runnable {
        @Override
        public void run() {
            int ci = 3;
            long cl = 2L;
            double cd = 2.5;
            Integer bi = 4;
            String cs = "ab", cs2 = "b";
            boolean cb = true;
            Order.Kind ck = Order.Kind.RUSH;
            List<Integer> li = List.of(1, 3, 4), el = List.of();
            List<String> ls = List.of("ab", "Kim");
            text(300, o -> !(o.getCustomer().getName().isBlank()));
            text(301, o -> ((!(o.getDescription().compareTo("ab") < 0) || (o.getDescription().equals(o.getDescription()) && ci > 2)) || !(!(o.getCustomer().getName().equals(o.getCustomer().getName())))));
            text(302, o -> ((o.getCustomer().getName().isEmpty() || o.getDescription().equals(cs)) || !(o.isActive() != cb)));
            same(303, o -> !(o.getCnt() != null));
            text(304, o -> ((o.getTotal()) + 0 != cd || o.getDescription().equals(cs)));
            text(305, o -> ((((o.getCustomer().getGrade()) + 0 < o.getCnt() && o.getCustomer().getName().isEmpty()) && (o.getDescription().equals(cs) || o.getKind() == ck)) && ((o.getCustomer().getName().equals(cs) || o.getKind() == ck) || !(o.getKind() == ck))));
            text(306, o -> ((o.getDescription().compareTo("ab") > 0 || o.getDescription().contains(cs2)) || !(o.getKind() == ck)));
            text(307, o -> ((o.getKind() == ck && o.getCustomer().getName().compareTo("ab") >= 0) || !(o.getCustomer() == null)));
            text(308, o -> ((o.getDescription().equals(o.getDescription()) && o.getPrice() > o.getTex()) && (li.contains(o.getCnt()) || (o.getCustomer().getGrade()) + 0 != o.getTex())));
            text(309, o -> (((li.contains(o.getCustomer().getGrade()) || o.getDescription().compareTo("ab") <= 0) || ((bi) + 0 <= o.getStatus() || o.getCustomer().getName().compareTo("ab") != 0)) || (o.getCnt()) + 0 >= cl));
            text(310, o -> o.getCustomer().getName().substring(0, 1).equals(o.getDescription()));
            text(311, o -> (o.getDescription().equals(o.getDescription()) || (o.getTex() < 1 || o.getCnt() == null)));
            text(312, o -> (o.getCustomer().getName().isBlank() && (o.getCustomer().getName().startsWith("a") || o.getTex() <= cd)));
            text(313, o -> o.getDescription().isBlank());
            same(314, o -> (o.getPrice() == bi || o.getCustomer() != null));
            same(315, o -> ((li.contains(o.getCnt()) && (o.getCustomer().getGrade()) + 0 < 2.5) || (o.getCnt() - ci) <= o.getPrice()));
            same(316, o -> (ci > 2 && (o.getStatus() <= o.getTotal() || 0.5 == o.getCnt())));
            text(317, o -> (!(ls.contains(o.getDescription())) || !((o.getCustomer().getGrade()) + 0 >= 2.5)));
            text(318, o -> (o.getCustomer().getName().compareTo("ab") < 0 || o.getPrice() >= o.getCustomer().getGrade()));
            text(319, o -> !(((o.isActive() == cb && o.getDescription().isEmpty()) && o.getCustomer().getName().substring(0, 1).contains("a"))));
            text(320, o -> !((o.getCustomer().getName().equals(o.getCustomer().getName()) && li.contains(o.getCnt()))));
            text(321, o -> ((o.getCnt() == null && 2.5 < o.getTex()) || !(o.getDescription().endsWith(cs2))));
            same(322, o -> ((o.getCustomer().getGrade()) + 0 < o.getCnt() && li.contains(o.getCnt())));
            same(323, o -> (!(el.contains(o.getCnt())) && (o.isActive() || o.isActive())));
            same(324, o -> !(o.getKind() == ck));
            same(325, o -> -o.getTex() <= cd);
            text(326, o -> (!(o.getCustomer().getName().isBlank()) || (o.getCustomer().getName().compareTo("ab") >= 0 && o.isActive())));
            text(327, o -> ((3 < o.getPrice() && (o.getTotal()) + 0 == o.getTex()) || (li.contains(o.getCustomer().getGrade()) || o.getDescription().equals(o.getCustomer().getName()))));
            text(328, o -> (Math.min(ci, 4) < 3 || (o.getKind() == ck && o.getDescription().compareTo("ab") >= 0)));
            same(329, o -> (o.getCustomer().getGrade()) + 0 >= 1);
        }
    }

    /** Conditions 330 to 359. */
    class Part11 implements Runnable {
        @Override
        public void run() {
            int ci = 3;
            long cl = 2L;
            double cd = 2.5;
            Integer bi = 4;
            String cs = "ab", cs2 = "b";
            boolean cb = true;
            Order.Kind ck = Order.Kind.RUSH;
            List<Integer> li = List.of(1, 3, 4), el = List.of();
            List<String> ls = List.of("ab", "Kim");
            text(330, o -> !((1 < ((double) o.getStatus()) && o.getDescription().equals(cs))));
            same(331, o -> !(((el.contains(o.getCnt()) || li.contains(o.getCustomer().getGrade())) || (li.contains(o.getCnt()) || (o.getCustomer().getGrade()) + 0 < o.getPrice()))));
            same(332, o -> (((o.getCnt() + o.getTotal()) + ci) == (o.getCustomer().getGrade() * Math.max(ci, 4)) || ((o.getKind() == ck || li.contains(o.getCustomer().getGrade())) && (o.getTex() > ci || (o.getCustomer().getGrade()) + 0 == o.getCnt()))));
            text(333, o -> o.getDescription().trim().compareTo("ab") < 0);
            same(334, o -> ((o.getCustomer().getGrade()) + 0 != bi && 3 < o.getPrice()));
            same(335, o -> ((o.getTotal()) + 0 == 3 && o.getCustomer() != null));
            text(336, o -> ((o.getKind() != null && o.getCustomer().getName().equals(cs)) && ci > 2));
            text(337, o -> ((((o.getCustomer().getGrade()) + 0 > 2.5 || o.getDescription().startsWith(cs2)) || (ci > 2 || el.contains(o.getCnt()))) && o.getDescription().equals("ab")));
            same(338, o -> (o.getCustomer().getGrade() % 3) <= 3);
            text(339, o -> (o.getCustomer().getName().length() >= bi || ((o.getStatus() <= 2 && o.getDescription().startsWith(cs2)) || (o.getCustomer().getName().equals(cs) && (o.getCustomer().getGrade()) + 0 >= 3))));
            same(340, o -> (o.getStatus() != ci || o.getPrice() <= o.getCnt()));
            same(341, o -> !((o.isActive() == cb || o.getPrice() >= ci)));
            text(342, o -> !((o.getDescription().endsWith("a") || el.contains(o.getCnt()))));
            text(343, o -> ((o.getDescription().equals(cs) || o.getDescription().endsWith(cs2)) && (o.getTotal() - 2.5) >= 0.5));
            text(344, o -> !((o.getPrice() < cd && o.getDescription().compareTo("ab") == 0)));
            same(345, o -> o.isActive() == cb);
            same(346, o -> ((((double) o.getStatus()) + 3) + bi) >= 1);
            same(347, o -> !((o.getCnt()) + 0 >= o.getStatus()));
            same(348, o -> (cb || (o.getKind() != ck || (bi) + 0 < o.getCustomer().getGrade())));
            text(349, o -> (!(0.5 <= o.getTex()) && (o.getKind() != ck && o.getCustomer().getName().compareTo("ab") <= 0)));
            text(350, o -> (o.getCustomer().getName().isEmpty() || o.getCustomer().getName().startsWith(cs2)));
            same(351, o -> !((o.getPrice() <= cd || o.getKind() != ck)));
            same(352, o -> (o.getTotal() == null && o.getStatus() <= 2));
            same(353, o -> -o.getPrice() == cd);
            same(354, o -> o.getTex() == ((double) o.getCnt()));
            same(355, o -> ((o.isActive() || 2 != o.getTex()) && li.contains(o.getCnt())));
            same(356, o -> (o.getPrice() <= Math.min(ci, 4) || (o.getStatus() == o.getStatus() || o.getStatus() < o.getCustomer().getGrade())));
            same(357, o -> ci != o.getStatus());
            text(358, o -> (o.getDescription().equals(cs) || (li.contains(o.getCnt()) && o.getDescription().compareTo("ab") == 0)));
            same(359, o -> ((o.getPrice() > o.getTex() || o.getKind() != ck) || ((o.getTotal()) + 0 >= o.getTex() || o.getCnt() != null)));
        }
    }
}
