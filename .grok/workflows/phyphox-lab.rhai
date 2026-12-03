let meta = #{
    name: "phyphox-lab",
    description: "Specialist review of the Lab tab against the phyphox spec: Firebase, battery, and CPU",
    when_to_use: "After a Lab change, to have Firebase, battery, and CPU specialists read the spec and the code.",
    phases: [
        #{ title: "Review", detail: "one specialist per field" },
        #{ title: "Report", detail: "combine the notes" },
    ],
};

let note_schema = #{
    "type": "object",
    "required": ["field", "ok", "note"],
    "properties": #{
        "field": #{ "type": "string" },
        "ok": #{ "type": "boolean" },
        "note": #{ "type": "string" },
    },
};

phase("Review");
let fields = ["Firebase schema and sync", "battery while sensors run", "CPU threads and allocations"];
let jobs = [];
for f in fields {
    let prompt = "You are the specialist for " + f + " on KineticCap. Read docs/phyphox_lab_spec.md section 5, 6, and 9, and the Lab code under app/src/main/java/com/kineticcap/mocap/lab/. Use read_file. Say whether the current code matches that part of the spec. ok=true only if you read the files. Keep note under 80 words.";
    jobs.push(#{
        prompt: prompt,
        label: "specialist",
        capability_mode: "read-only",
        output_schema: note_schema,
    });
}
let results = parallel(jobs);

phase("Report");
let notes = [];
for r in results {
    if r != () && r.success && r.output != () {
        notes.push(r.output);
    }
}
complete(#{ summary: notes.len().to_string() + " specialist notes", notes: notes });
