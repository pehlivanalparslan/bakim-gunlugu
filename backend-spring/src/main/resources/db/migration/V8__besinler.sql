-- Kişinin etiketten okuyup veya yazıp kaydettiği besinler; ad ve değerler payload içinde şifrelidir.
CREATE TABLE sealed_food (id TEXT PRIMARY KEY, payload ${blob} NOT NULL);
