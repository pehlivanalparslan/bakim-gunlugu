package org.bakimgunlugu;

import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Bakım devri. Görev ve istek kimliklerini istemci üretir: yanıtı kaybolan istek yinelenince ikinci işlem oluşmaz. */
@RestController
@RequestMapping("/api/v1/tasks")
class TaskController {
    private final Tasks tasks;
    private final Plans plans;
    private final FamilyFeed feed;

    TaskController(Tasks tasks, Plans plans, FamilyFeed feed) {
        this.tasks = tasks;
        this.plans = plans;
        this.feed = feed;
    }

    @GetMapping
    TaskModel.TasksView view(Person person) {
        return tasks.view(person);
    }

    @PutMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void create(Person person, @PathVariable("id") UUID id, @RequestBody TaskModel.Input input) {
        // Açılmış görev paket bitince de görülür, üstlenilir ve bildirilir.
        plans.require(Plan.Feature.TASKS);
        tasks.create(person, id, input);
        feed.taskChanged(person, id);
    }

    @PutMapping("/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void read(Person person, @PathVariable("id") UUID id) {
        tasks.read(person, id);
    }

    @PutMapping(path = "/{id}/actions/{request}", consumes = MediaType.APPLICATION_JSON_VALUE)
    TaskModel.View act(Person person, @PathVariable("id") UUID id, @PathVariable("request") UUID request, @RequestBody TaskModel.ActionInput input) {
        var task = tasks.act(person, id, request, input);
        feed.taskChanged(person, id);
        return task;
    }
}
