package com.campuscore.teamup;

import jakarta.servlet.http.HttpSession;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

@SpringBootApplication
@Controller
public class TeamUpApplication {
    public static void main(String[] a) { SpringApplication.run(TeamUpApplication.class, a); }

    private final JdbcTemplate db;
    private final BCryptPasswordEncoder enc = new BCryptPasswordEncoder();
    private final String adminEmail;
    TeamUpApplication(JdbcTemplate db, @Value("${teamup.admin-email:admin@teamup.local}") String adminEmail) { this.db = db; this.adminEmail = adminEmail; }

    // adds columns to databases created by an earlier version of the project
    @jakarta.annotation.PostConstruct
    void migrate() {
        addColumn("team_request", "skills_text", "VARCHAR(255) NULL");
        addColumn("team_request", "occ_no", "INT NULL");
        addColumn("team_request", "contact_link", "VARCHAR(255) NULL");
        addColumn("users", "degree", "VARCHAR(150) NULL");
        addColumn("user_course", "occ", "INT NULL");
    }
    void addColumn(String table, String column, String ddl) {
        Integer n = db.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=? AND column_name=?", Integer.class, table, column);
        if (n != null && n == 0) db.execute("ALTER TABLE " + table + " ADD COLUMN " + column + " " + ddl);
    }

    @ModelAttribute("admin")
    boolean adminFlag(HttpSession s) { return isAdmin(s); }
    boolean isAdmin(HttpSession s) {
        Integer u = uid(s);
        return u != null && db.queryForList("SELECT role FROM users WHERE id=? AND role='ADMIN'", String.class, u).size() > 0;
    }

    // -1 = logged out; otherwise number of unread notifications (shown in the menu)
    @ModelAttribute("unread")
    int unread(HttpSession s) {
        Integer u = uid(s);
        return u == null ? -1 : db.queryForObject("SELECT COUNT(*) FROM notification WHERE user_id=? AND is_read=0", Integer.class, u);
    }
    // a user removed by the administrator is logged out on the next click
    Integer uid(HttpSession s) {
        Integer u = (Integer) s.getAttribute("uid");
        if (u != null && db.queryForObject("SELECT COUNT(*) FROM users WHERE id=?", Integer.class, u) == 0) { s.removeAttribute("uid"); return null; }
        return u;
    }
    void notifyUser(int user, String msg) { db.update("INSERT INTO notification(user_id,message) VALUES(?,?)", user, msg); }
    Set<String> set(String sql, int id) { return new HashSet<>(db.queryForList(sql, String.class, id)); }
    static final String SQL_COURSES = "SELECT course_code FROM user_course WHERE user_id=?";
    static final String SQL_SKILLS = "SELECT s.name FROM user_skill us JOIN skills s ON s.id=us.skill_id WHERE us.user_id=?";
    static final String SQL_SLOTS = "SELECT CONCAT(day_name,'-',part_name) FROM availability WHERE user_id=?";

    // normalises a typed course ID (e.g. " wix 2002 " -> WIX2002); returns null if it does not look like a course ID
    String cleanCourse(String c) {
        if (c == null) return null;
        c = c.trim().toUpperCase().replaceAll("\\s+", "");
        return c.matches("[A-Z]{2,4}[0-9]{3,4}[A-Z]?") ? c : null;
    }

    // only WhatsApp and Telegram group links are accepted
    boolean validLink(String l) {
        return l.length() <= 255 && !l.contains(" ") && (l.startsWith("https://chat.whatsapp.com/") || l.startsWith("https://t.me/"));
    }

    // ---------- account ----------
    @GetMapping("/") String home(HttpSession s) { return uid(s) == null ? "redirect:/login" : isAdmin(s) ? "redirect:/admin" : "redirect:/requests"; }
    @GetMapping("/login") String loginForm() { return "login"; }
    @PostMapping("/login")
    String login(@RequestParam String email, @RequestParam String password, HttpSession s, Model m) {
        List<Map<String, Object>> r = db.queryForList("SELECT id,password_hash FROM users WHERE email=?", email.trim().toLowerCase());
        if (r.isEmpty() || !enc.matches(password, (String) r.get(0).get("password_hash"))) {
            m.addAttribute("error", "Wrong email or password."); return "login";
        }
        s.setAttribute("uid", r.get(0).get("id")); return isAdmin(s) ? "redirect:/admin" : "redirect:/requests";
    }
    @GetMapping("/register") String registerForm() { return "register"; }
    @PostMapping("/register")
    String register(@RequestParam String name, @RequestParam String email, @RequestParam String password, HttpSession s, Model m) {
        email = email.trim().toLowerCase();
        if (name.trim().isEmpty() || name.trim().length() > 100 || email.length() > 120) { m.addAttribute("error", "Enter your name (up to 100 characters) and a valid email."); return "register"; }
        if (password.length() < 6) { m.addAttribute("error", "Password must be at least 6 characters."); return "register"; }
        if (db.queryForObject("SELECT COUNT(*) FROM users WHERE email=?", Integer.class, email) > 0) {
            m.addAttribute("error", "This email is already registered."); return "register";
        }
        db.update("INSERT INTO users(name,email,password_hash,role) VALUES(?,?,?,?)", name.trim(), email, enc.encode(password), email.equals(adminEmail.toLowerCase()) ? "ADMIN" : "STUDENT");
        s.setAttribute("uid", db.queryForObject("SELECT id FROM users WHERE email=?", Integer.class, email));
        return "redirect:/profile?msg=created";
    }
    @GetMapping("/logout") String logout(HttpSession s) { s.invalidate(); return "redirect:/login"; }

    // ---------- profile ----------
    @GetMapping("/profile")
    String profile(HttpSession s, Model m) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        m.addAttribute("me", db.queryForMap("SELECT name,email,degree FROM users WHERE id=?", u));
        m.addAttribute("courses", db.queryForList("SELECT code FROM courses ORDER BY code", String.class));
        m.addAttribute("skills", db.queryForList("SELECT id,name FROM skills ORDER BY name"));
        m.addAttribute("myCourses", set(SQL_COURSES, u));
        m.addAttribute("myCourseList", db.queryForList("SELECT course_code,occ FROM user_course WHERE user_id=? ORDER BY course_code", u));
        m.addAttribute("mySkills", db.queryForList("SELECT skill_id FROM user_skill WHERE user_id=?", Integer.class, u));
        m.addAttribute("mySlots", set(SQL_SLOTS, u));
        m.addAttribute("days", List.of("Mon", "Tue", "Wed", "Thu", "Fri"));
        m.addAttribute("parts", List.of("AM", "PM", "Eve")); m.addAttribute("occs", List.of(1, 2, 3, 4));
        return "profile";
    }
    @PostMapping("/profile")
    String saveProfile(@RequestParam String name, @RequestParam(defaultValue = "") String degree,
                       @RequestParam(required = false) List<Integer> skill, @RequestParam(required = false) List<String> slot, HttpSession s) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        if (name.trim().isEmpty() || name.trim().length() > 100 || degree.trim().length() > 150) return "redirect:/profile?msg=badname";
        db.update("UPDATE users SET name=?,degree=? WHERE id=?", name.trim(), degree.trim(), u);
        db.update("DELETE FROM user_skill WHERE user_id=?", u);
        db.update("DELETE FROM availability WHERE user_id=?", u);
        if (skill != null) for (int k : skill) db.update("INSERT INTO user_skill VALUES(?,?)", u, k);
        if (slot != null) for (String x : slot) { String[] p = x.split("-"); db.update("INSERT INTO availability VALUES(?,?,?)", u, p[0], p[1]); }
        return "redirect:/profile?saved";
    }

    @PostMapping("/profile/course/add")
    String addCourse(@RequestParam String course, @RequestParam(defaultValue = "0") int occ, HttpSession s) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        String c = cleanCourse(course);
        if (c == null) return "redirect:/profile?msg=badcourse";
        if (occ < 1 || occ > 99) return "redirect:/profile?msg=badocc";
        db.update("INSERT IGNORE INTO courses(code) VALUES(?)", c);
        // adding the same course again just updates its OCC
        db.update("INSERT INTO user_course(user_id,course_code,occ) VALUES(?,?,?) ON DUPLICATE KEY UPDATE occ=VALUES(occ)", u, c, occ);
        return "redirect:/profile";
    }

    @PostMapping("/profile/course/remove")
    String removeCourse(@RequestParam String course, HttpSession s) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        db.update("DELETE FROM user_course WHERE user_id=? AND course_code=?", u, course);
        return "redirect:/profile";
    }

    @PostMapping("/profile/course/clear")
    String clearCourses(HttpSession s) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        db.update("DELETE FROM user_course WHERE user_id=?", u);
        return "redirect:/profile";
    }

    // ---------- team requests ----------
    @GetMapping("/requests")
    String requests(@RequestParam(defaultValue = "") String type, @RequestParam(defaultValue = "") String course,
                    @RequestParam(defaultValue = "0") int skill, HttpSession s, Model m) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        if (type.equals("Hackathon")) course = "";
        m.addAttribute("list", db.queryForList(
            "SELECT r.*,u.name poster,COALESCE((SELECT GROUP_CONCAT(k.name SEPARATOR ', ') FROM request_skill rs JOIN skills k ON k.id=rs.skill_id WHERE rs.request_id=r.id),r.skills_text) skills,"
            + "(SELECT a.status FROM application a WHERE a.request_id=r.id AND a.applicant_id=?) my_status,"
            + "(SELECT COUNT(*) FROM application c WHERE c.request_id=r.id AND c.status='APPROVED') approved,"
            + "(SELECT COUNT(*) FROM user_course uc WHERE uc.user_id=? AND uc.course_code=r.course_code AND uc.occ=r.occ_no) occ_match "
            + "FROM team_request r JOIN users u ON u.id=r.poster_id WHERE r.status='OPEN' "
            + "AND (?='' OR r.type=?) AND (?='' OR r.course_code=?) "
            + "AND (?=0 OR EXISTS(SELECT 1 FROM request_skill x WHERE x.request_id=r.id AND x.skill_id=?) OR r.skills_text LIKE CONCAT('%',(SELECT name FROM skills WHERE id=?),'%')) ORDER BY r.created_at DESC",
            u, u, type, type, course, course, skill, skill, skill));
        m.addAttribute("meId", u);
        m.addAttribute("courses", db.queryForList("SELECT code FROM courses ORDER BY code", String.class));
        m.addAttribute("skills", db.queryForList("SELECT id,name FROM skills ORDER BY name"));
        m.addAttribute("types", List.of("Course", "Hackathon")); m.addAttribute("fType", type); m.addAttribute("fCourse", course); m.addAttribute("fSkill", skill);
        return "requests";
    }
    @GetMapping("/post")
    String postForm(HttpSession s, Model m) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        m.addAttribute("courses", db.queryForList("SELECT code FROM courses ORDER BY (code IN (SELECT course_code FROM user_course WHERE user_id=?)) DESC, code", String.class, u));
        m.addAttribute("skills", db.queryForList("SELECT id,name FROM skills ORDER BY name"));
        return "post";
    }
    @PostMapping("/post")
    String post(@RequestParam String title, @RequestParam String type, @RequestParam(defaultValue = "") String course, @RequestParam int need,
                @RequestParam(defaultValue = "") String description, @RequestParam(required = false) List<Integer> skill,
                @RequestParam(defaultValue = "") String skillsText, @RequestParam(defaultValue = "") String contactLink,
                @RequestParam(defaultValue = "0") int occ, HttpSession s) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        // the server repeats the checks of the form, so an invalid post is never saved
        if (title.trim().isEmpty() || title.trim().length() > 150 || need < 1 || need > 6 || skillsText.trim().length() > 255
            || !(type.equals("Course") || type.equals("Hackathon"))) return "redirect:/post?msg=badform";
        String cc = null;
        if (type.equals("Course")) {
            cc = cleanCourse(course);
            if (cc == null) return "redirect:/post?msg=badcourse";
            db.update("INSERT IGNORE INTO courses(code) VALUES(?)", cc);
        }
        final String courseCode = cc;
        String lk = contactLink.trim();
        if (!lk.isEmpty() && !validLink(lk)) return "redirect:/post?msg=badlink";
        final String link = lk.isEmpty() ? null : lk;
        GeneratedKeyHolder kh = new GeneratedKeyHolder();
        db.update(c -> {
            PreparedStatement p = c.prepareStatement("INSERT INTO team_request(poster_id,title,type,course_code,need,description,skills_text,occ_no,contact_link) VALUES(?,?,?,?,?,?,?,?,?)", Statement.RETURN_GENERATED_KEYS);
            p.setInt(1, u); p.setString(2, title.trim()); p.setString(3, type);
            p.setString(4, courseCode);
            p.setInt(5, Math.max(1, need)); p.setString(6, description.trim());
            p.setString(7, type.equals("Course") && !skillsText.trim().isEmpty() ? skillsText.trim() : null);
            if (type.equals("Course") && occ > 0) p.setInt(8, occ); else p.setNull(8, java.sql.Types.INTEGER);
            p.setString(9, link);
            return p;
        }, kh);
        int id = kh.getKey().intValue();
        if (type.equals("Hackathon") && skill != null) for (int k : skill) db.update("INSERT INTO request_skill VALUES(?,?)", id, k);
        return "redirect:/my";
    }

    // ---------- applications ----------
    @PostMapping("/apply/{id}")
    String apply(@PathVariable int id, HttpSession s) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        List<Map<String, Object>> r = db.queryForList("SELECT poster_id,title,need,(SELECT COUNT(*) FROM application a WHERE a.request_id=team_request.id AND a.status='APPROVED') approved FROM team_request WHERE id=? AND status='OPEN'", id);
        if (r.isEmpty()) return "redirect:/requests?msg=closed";
        Map<String, Object> q = r.get(0);
        if (((Number) q.get("poster_id")).intValue() == u) return "redirect:/requests?msg=own";
        if (((Number) q.get("approved")).intValue() >= ((Number) q.get("need")).intValue()) return "redirect:/requests?msg=full";
        if (db.update("INSERT IGNORE INTO application(request_id,applicant_id) VALUES(?,?)", id, u) > 0) {
            String me = db.queryForObject("SELECT name FROM users WHERE id=?", String.class, u);
            notifyUser(((Number) q.get("poster_id")).intValue(), me + " applied to \"" + q.get("title") + "\".");
            return "redirect:/requests?msg=sent";
        }
        return "redirect:/requests?msg=applied";
    }
    // the owner can delete their own post; applicants are notified
    @PostMapping("/request/{id}/delete")
    String deleteOwn(@PathVariable int id, HttpSession s) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        List<Map<String, Object>> r = db.queryForList("SELECT title FROM team_request WHERE id=? AND poster_id=?", id, u);
        if (r.isEmpty()) return "redirect:/my?msg=notowner";
        else {
            for (Integer a : db.queryForList("SELECT applicant_id FROM application WHERE request_id=?", Integer.class, id))
                notifyUser(a, "The request \"" + r.get(0).get("title") + "\" was deleted by its owner.");
            db.update("DELETE FROM team_request WHERE id=? AND poster_id=?", id, u);
        }
        return "redirect:/my?msg=deleted";
    }
    @PostMapping("/withdraw/{id}")
    String withdraw(@PathVariable int id, HttpSession s) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        db.update("DELETE FROM application WHERE request_id=? AND applicant_id=? AND status='PENDING'", id, u);
        return "redirect:/requests";
    }
    @GetMapping("/my")
    String my(HttpSession s, Model m) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        List<Map<String, Object>> mine = db.queryForList("SELECT id,title,type,course_code,need,contact_link,(SELECT COUNT(*) FROM application c WHERE c.request_id=team_request.id AND c.status='APPROVED') approved FROM team_request WHERE poster_id=? ORDER BY created_at DESC", u);
        for (Map<String, Object> q : mine)
            q.put("apps", db.queryForList("SELECT a.id,a.status,u.name FROM application a JOIN users u ON u.id=a.applicant_id WHERE a.request_id=? ORDER BY a.created_at", q.get("id")));
        m.addAttribute("mine", mine);
        // the group link is sent only to approved members
        m.addAttribute("applied", db.queryForList("SELECT r.title,a.status,CASE WHEN a.status='APPROVED' THEN r.contact_link END link FROM application a JOIN team_request r ON r.id=a.request_id WHERE a.applicant_id=? ORDER BY a.created_at DESC", u));
        return "my";
    }
    @PostMapping("/decide")
    String decide(@RequestParam int id, @RequestParam String status, HttpSession s) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        if (!status.equals("APPROVED") && !status.equals("REJECTED")) return "redirect:/my";
        // only the poster of the request may decide
        List<Map<String, Object>> r = db.queryForList("SELECT a.applicant_id,r.title FROM application a JOIN team_request r ON r.id=a.request_id WHERE a.id=? AND r.poster_id=? AND a.status='PENDING'", id, u);
        if (!r.isEmpty()) {
            if (status.equals("APPROVED")) {
                Map<String, Object> c = db.queryForMap("SELECT r.need,(SELECT COUNT(*) FROM application x WHERE x.request_id=r.id AND x.status='APPROVED') ap FROM application a JOIN team_request r ON r.id=a.request_id WHERE a.id=?", id);
                if (((Number) c.get("ap")).intValue() >= ((Number) c.get("need")).intValue()) return "redirect:/my?msg=full";
            }
            db.update("UPDATE application SET status=? WHERE id=?", status, id);
            notifyUser((Integer) r.get(0).get("applicant_id"), "Your application to \"" + r.get(0).get("title") + "\" was " + status.toLowerCase() + ".");
        }
        return "redirect:/my";
    }

    @PostMapping("/remove-member")
    String removeMember(@RequestParam int id, HttpSession s) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        List<Map<String, Object>> r = db.queryForList("SELECT a.applicant_id,r.title FROM application a JOIN team_request r ON r.id=a.request_id WHERE a.id=? AND r.poster_id=? AND a.status='APPROVED'", id, u);
        if (!r.isEmpty()) {
            db.update("DELETE FROM application WHERE id=?", id);
            notifyUser(((Number) r.get(0).get("applicant_id")).intValue(), "You were removed from \"" + r.get(0).get("title") + "\" by the poster.");
        }
        return "redirect:/my?msg=removed";
    }

    @PostMapping("/request/{id}/link")
    String saveLink(@PathVariable int id, @RequestParam(defaultValue = "") String link, HttpSession s) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        link = link.trim();
        if (!link.isEmpty() && !validLink(link)) return "redirect:/my?msg=badlink";
        List<Map<String, Object>> r = db.queryForList("SELECT title FROM team_request WHERE id=? AND poster_id=?", id, u);
        if (!r.isEmpty()) {
            db.update("UPDATE team_request SET contact_link=? WHERE id=? AND poster_id=?", link.isEmpty() ? null : link, id, u);
            if (!link.isEmpty())
                for (Integer a : db.queryForList("SELECT applicant_id FROM application WHERE request_id=? AND status='APPROVED'", Integer.class, id))
                    notifyUser(a, "The leader of \"" + r.get(0).get("title") + "\" added a group chat link. Open My teams to join.");
        }
        return "redirect:/my?msg=linksaved";
    }

    // ---------- recommendation ----------
    Map<String, Integer> occMap(int id) {
        Map<String, Integer> r = new HashMap<>();
        for (Map<String, Object> x : db.queryForList("SELECT course_code,occ FROM user_course WHERE user_id=?", id))
            r.put((String) x.get("course_code"), x.get("occ") == null ? null : ((Number) x.get("occ")).intValue());
        return r;
    }

    @GetMapping("/mates")
    String mates(HttpSession s, Model m) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        m.addAttribute("posts", db.queryForList("SELECT id,title,type,course_code,occ_no,need,(SELECT COUNT(*) FROM application c WHERE c.request_id=team_request.id AND c.status='APPROVED') approved FROM team_request WHERE poster_id=? ORDER BY created_at DESC", u));
        return "mates";
    }

    @GetMapping("/mates/{id}")
    String matesFor(@PathVariable int id, HttpSession s, Model m) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        List<Map<String, Object>> rq = db.queryForList("SELECT id,title,type,course_code,occ_no,skills_text FROM team_request WHERE id=? AND poster_id=?", id, u);
        if (rq.isEmpty()) return "redirect:/mates";
        Map<String, Object> post = rq.get(0);
        String course = (String) post.get("course_code");
        Integer occ = post.get("occ_no") == null ? null : ((Number) post.get("occ_no")).intValue();
        // skills the post needs: the ticked skills (hackathon) or skill names found in the typed text (course)
        Set<String> need = set("SELECT k.name FROM request_skill rs JOIN skills k ON k.id=rs.skill_id WHERE rs.request_id=?", id);
        String txt = post.get("skills_text") == null ? "" : ((String) post.get("skills_text")).toLowerCase();
        for (String k : db.queryForList("SELECT name FROM skills", String.class)) if (txt.contains(k.toLowerCase())) need.add(k);
        Set<String> mySlots = set(SQL_SLOTS, u);
        List<Integer> approved = db.queryForList("SELECT applicant_id FROM application WHERE request_id=? AND status='APPROVED'", Integer.class, id);
        List<Integer> pending = db.queryForList("SELECT applicant_id FROM application WHERE request_id=? AND status='PENDING'", Integer.class, id);
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> o : db.queryForList("SELECT id,name,degree FROM users WHERE id<>? AND role<>'ADMIN'", u)) {
            int pid = (Integer) o.get("id"), score = 0;
            if (approved.contains(pid)) continue;   // already in the team
            List<String> why = new ArrayList<>();
            Map<String, Integer> oc = occMap(pid);
            if (course != null && oc.containsKey(course)) {
                score += 3; why.add("takes " + course);
                if (occ != null && occ.equals(oc.get(course))) { score += 2; why.add("same OCC " + occ); }
            }
            Set<String> has = set(SQL_SKILLS, pid); has.retainAll(need);
            if (!has.isEmpty()) { score += 2 * has.size(); why.add("has needed skills: " + String.join(", ", has)); }
            Set<String> sl = set(SQL_SLOTS, pid); sl.retainAll(mySlots);
            if (!sl.isEmpty()) { score += sl.size(); why.add(sl.size() + " free slot(s) shared with you"); }
            o.put("score", score); o.put("applied", pending.contains(pid));
            o.put("why", why.isEmpty() ? "No overlap yet" : String.join("; ", why)); out.add(o);
        }
        out.sort((a, b) -> (Integer) b.get("score") - (Integer) a.get("score"));
        m.addAttribute("post", post); m.addAttribute("list", out);
        return "matepost";
    }

    // ---------- notifications ----------
    @GetMapping("/notifications")
    String notifications(HttpSession s, Model m) {
        Integer u = uid(s); if (u == null) return "redirect:/login";
        m.addAttribute("list", db.queryForList("SELECT message,is_read,DATE_FORMAT(created_at,'%d %b %Y, %H:%i') sent FROM notification WHERE user_id=? ORDER BY id DESC", u));
        db.update("UPDATE notification SET is_read=1 WHERE user_id=?", u);
        return "notifications";
    }

    // ---------- administrator ----------
    @GetMapping("/admin")
    String admin(HttpSession s, Model m) {
        if (!isAdmin(s)) return "redirect:/login";
        m.addAttribute("users", db.queryForList("SELECT id,name,email,role FROM users ORDER BY id"));
        m.addAttribute("reqs", db.queryForList("SELECT r.id,r.title,r.type,r.status,u.name poster FROM team_request r JOIN users u ON u.id=r.poster_id ORDER BY r.created_at DESC"));
        return "admin";
    }
    @PostMapping("/admin/request/{id}/delete")
    String deleteRequest(@PathVariable int id, HttpSession s) {
        if (!isAdmin(s)) return "redirect:/login";
        return db.update("DELETE FROM team_request WHERE id=?", id) > 0 ? "redirect:/admin?msg=postremoved" : "redirect:/admin";
    }
    @PostMapping("/admin/user/{id}/delete")
    String deleteUser(@PathVariable int id, HttpSession s) {
        // an administrator cannot delete their own account
        if (!isAdmin(s)) return "redirect:/login";
        return db.update("DELETE FROM users WHERE id=? AND role<>'ADMIN'", id) > 0 ? "redirect:/admin?msg=userremoved" : "redirect:/admin?msg=refused";
    }
}