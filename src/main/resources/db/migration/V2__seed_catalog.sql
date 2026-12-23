-- Fictional movies for the demo
insert into movies (title, genre, language, duration_min, certificate, description, accent_color) values
    ('The Last Monsoon',      'Drama',     'Hindi',   142, 'UA', 'Three generations of a Konkan fishing family face the season that changes everything.', '#1f6f8b'),
    ('Orbit Zero',            'Sci-Fi',    'English', 128, 'UA', 'A rescue crew has 90 minutes to bring a failing space station home.',                   '#3b2f80'),
    ('Marina Food Trucks'  ,  'Comedy',    'Tamil',   118, 'U',  'Two rival food-truck owners are forced to share one parking spot.',                     '#c2571a'),
    ('Shadows of Hampi',      'Thriller',  'Kannada', 135, 'A',  'An archaeologist finds a message carved yesterday into a 500-year-old wall.',            '#5b3a29'),
    ('Kite Runner Kids',      'Animation', 'English',  96, 'U',  'A shy girl and a talking kite enter the city''s biggest sky festival.',                   '#2f8f5b');

insert into screens (theatre_name, screen_name, city) values
    ('Galaxy Cinemas, MG Road', 'Screen 1', 'Bengaluru'),
    ('Galaxy Cinemas, MG Road', 'Screen 2', 'Bengaluru'),
    ('Starlight Multiplex',     'Audi 1',   'Bengaluru');

-- Every screen: rows A-J, 14 seats per row. Rows I and J (the back rows) are PREMIUM.
insert into seats (screen_id, row_label, seat_number, seat_type)
select s.id,
       chr(64 + r),
       n,
       case when r >= 9 then 'PREMIUM' else 'REGULAR' end
from screens s
cross join generate_series(1, 10) as r
cross join generate_series(1, 14) as n;

-- Shows are created by the application on startup (ShowScheduler), always for the next few days.
