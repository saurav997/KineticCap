let meta = #{
    name: "capture-still",
    description: "Check the live camera-still warning against the capture QC research and the shipped code",
    when_to_use: "After the Record still-check changes. /capture-still",
    phases: [
        #{ title: "Read", detail: "Research note and shipped functions" },
        #{ title: "Verify", detail: "One skeptic per claim" },
    ],
};

let claim_schema = #{
    "type": "object",
    "required": ["claims"],
    "properties": #{
        "claims": #{
            "type": "array",
            "maxItems": 4,
            "items": #{
                "type": "object",
                "required": ["claim", "file"],
                "properties": #{
                    "claim": #{ "type": "string" },
                    "file": #{ "type": "string" },
                },
            },
        },
    },
};

let verdict_schema = #{
    "type": "object",
    "required": ["holds", "evidence"],
    "properties": #{
        "holds": #{ "type": "boolean" },
        "evidence": #{ "type": "string" },
    },
};

phase("Read");
let jobs = [];
let topics = [
    "gyroscope window versus gravity-only tilt",
    "Record screen sentence and session badge",
    "Firestore session fields beside the existing payload"
];
for topic in topics {
    let prompt = "Read docs/research/opencap-parity/17-capture-qc.md and the KineticCap sources before you answer. ";
    prompt += "Topic: " + topic + ". ";
    prompt += "Use read_file and grep. Report at most 4 claims a reviewer can check in the shipped code. ";
    prompt += "Each claim names a file under app/src. Empty claims are valid only after you have opened the files.";
    jobs.push(#{
        prompt: prompt,
        label: "read:" + topic,
        capability_mode: "read-only",
        output_schema: claim_schema,
    });
}
let results = parallel(jobs);

let claims = [];
for result in results {
    if result != () && result.success && result.output.claims != () {
        for claim in result.output.claims {
            if claim.file.sub_string(0, 7) == "app/src" {
                claims.push(claim);
            }
        }
    }
}
if claims.len() == 0 {
    complete(#{ summary: "No checkable claims.", holds: 0 });
}

phase("Verify");
let checks = [];
for claim in claims {
    let prompt = "Read the file and refute this claim unless the code shows it. Claim: ";
    prompt += claim.claim + " File: " + claim.file + ". ";
    prompt += "Set holds true only with a line you read. Otherwise holds false.";
    checks.push(#{
        prompt: prompt,
        label: "check:" + claim.file,
        capability_mode: "read-only",
        output_schema: verdict_schema,
    });
}
let verdicts = parallel(checks);
let held = 0;
let index = 0;
for verdict in verdicts {
    if verdict != () && verdict.success && verdict.output.holds == true && verdict.output.evidence != "" {
        held += 1;
    }
    index += 1;
}
complete(#{ summary: held.to_string() + " claims held", holds: held, checked: claims.len() });
