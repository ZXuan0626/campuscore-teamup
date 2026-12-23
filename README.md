# CampusCore TeamUp (Java + MySQL)
Spring Boot 3 + Thymeleaf + MySQL (plain JDBC, so tables match the ERD exactly).

## Run
1. Install JDK 21 (17 or newer also works), Maven and MySQL 8. Start MySQL.
2. Edit `src/main/resources/application.properties` and set your MySQL password.
3. In this folder run: `mvn spring-boot:run`.
4. Open http://localhost:8080 and register. The database `teamup`, its tables, courses and skills are created automatically from `schema.sql`.

## Sample data for the demo
Start the application once, then run `demo-data.sql` in MySQL (MySQL Workbench: File > Open SQL Script > lightning button, or `mysql -u root -p < demo-data.sql`). Use it only on a new, empty database.
Accounts: aina@demo.test, daniel@demo.test, syafiqah@demo.test, kumar@demo.test, chloe@demo.test and admin@teamup.local. Password for all: demo1234.

## Run in VS Code
1. Install the JDK 21 (17 or newer also works), Maven, and in VS Code the "Extension Pack for Java" and "Spring Boot Extension Pack".
2. File > Open Folder, choose this folder. Wait for Java to finish loading the Maven project.
3. Open `TeamUpApplication.java` and click Run above `main`, or in the terminal run `mvn spring-boot:run`. Open http://localhost:8080.
4. Edit the Java code, HTML pages, CSS and `schema.sql` in VS Code.

## Administrator
Register with the email in `teamup.admin-email` (default `admin@teamup.local`) to get the Admin menu. The administrator can remove posts and users.

## Structure
- `schema.sql`: 10 tables (users, courses, skills, user_course, user_skill, availability, team_request, request_skill, application, notification).
- `TeamUpApplication.java`: all controllers (login, profile, requests, applications, recommendation, notifications). Split into controller/service/dao packages when you refactor.
- `templates/`: Thymeleaf pages. `static/style.css`: styling.

Not yet included: email verification, CSRF protection.
