package org.bakimgunlugu;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Aile akışı. Mesaj kimliğini istemci üretir: yanıtı kaybolan istek yinelenince ikinci mesaj oluşmaz. */
@RestController
@RequestMapping("/api/v1/feed")
class FamilyFeedController {
    private final FamilyFeed feed;

    FamilyFeedController(FamilyFeed feed) {
        this.feed = feed;
    }

    @GetMapping
    FamilyFeedModel.View view(Person person, @RequestParam(name = "day", required = false) String day) {
        return feed.view(person, day);
    }

    @PutMapping(path = "/messages/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void write(Person person, @PathVariable("id") UUID id, @RequestBody FamilyFeedModel.MessageInput input) {
        feed.write(person, id, input);
    }

    @DeleteMapping("/messages/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(Person person, @PathVariable("id") UUID id) {
        feed.delete(person, id);
    }

    @GetMapping("/news")
    FamilyFeedModel.NewsView news(Person person, @RequestParam(name = "after", required = false) String after) {
        return feed.news(person, after);
    }

    @GetMapping("/choice")
    FamilyFeedStore.Choice choice(Person person) {
        return feed.choice(person);
    }

    @PutMapping(path = "/choice", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void choose(Person person, @RequestBody FamilyFeedStore.Choice choice) {
        feed.choose(person, choice);
    }
}
