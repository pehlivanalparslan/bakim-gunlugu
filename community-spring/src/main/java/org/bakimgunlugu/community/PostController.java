package org.bakimgunlugu.community;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Sorular, sohbet ve bildirme. `space` yalnız denetçi için anlamlıdır. */
@RestController
@RequestMapping("/api/v1")
class PostController {
    record Appeal(String note) {}

    private final Posts posts;
    private final Members members;
    private final Moderation moderation;
    private final Clock clock;

    PostController(Posts posts, Members members, Moderation moderation, Clock clock) {
        this.posts = posts;
        this.members = members;
        this.moderation = moderation;
        this.clock = clock;
    }

    @GetMapping("/questions")
    List<Posts.View> questions(Member me, @RequestParam(required = false) String space, @RequestParam(required = false) String topic, @RequestParam(required = false) String before) {
        return posts.questions(me, me.space(space, clock.instant()), topic, before);
    }

    @GetMapping("/questions/{id}")
    Posts.Question question(Member me, @PathVariable UUID id) {
        return posts.question(me, id);
    }

    @PutMapping("/questions/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void ask(Member me, @PathVariable UUID id, @RequestParam(required = false) String space, @RequestBody Posts.NewPost input) {
        posts.ask(me, me.space(space, clock.instant()), id, input);
    }

    @PutMapping("/questions/{question}/answers/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void answer(Member me, @PathVariable UUID question, @PathVariable UUID id, @RequestBody Posts.NewPost input) {
        posts.answer(me, question, id, input);
    }

    @GetMapping("/chat")
    Posts.Chat chat(Member me, @RequestParam(required = false) String space) {
        return posts.chat(me, me.space(space, clock.instant()));
    }

    @PutMapping("/chat/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void say(Member me, @PathVariable UUID id, @RequestParam(required = false) String space, @RequestBody Posts.NewPost input) {
        posts.say(me, me.space(space, clock.instant()), id, input);
    }

    @DeleteMapping("/posts/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(Member me, @PathVariable UUID id) {
        posts.delete(me, id);
    }

    @GetMapping("/me/removed")
    List<Posts.Removed> removed(Member me) {
        return posts.removed(me);
    }

    @PutMapping("/posts/{id}/appeal")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void appeal(Member me, @PathVariable UUID id, @RequestBody Appeal input) {
        moderation.appeal(me, id, input.note());
    }

    @PutMapping("/posts/{post}/reports/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reportPost(Member me, @PathVariable UUID post, @PathVariable UUID id, @RequestBody Moderation.NewReport input) {
        moderation.reportPost(me, posts.visible(me, post.toString()), id, input);
    }

    @PutMapping("/members/{member}/reports/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reportMember(Member me, @PathVariable String member, @PathVariable UUID id, @RequestBody Moderation.NewReport input) {
        moderation.reportMember(me, members.find(member).orElseThrow(Refusal::missing), id, input);
    }
}
