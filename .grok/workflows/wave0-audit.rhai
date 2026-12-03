let meta = #{
    name: "wave0-audit",
    description: "Check the Wave 0 fixes against the research plan and the shipped code",
    when_to_use: "After the sync, cross-product, or twin-provenance fixes. /wave0-audit",
    phases: [
        #{ title: "Read", detail: "Plan and code" },
        #{ title: "Verify", detail: "One skeptic per claim" },
    ],
};

let claim_schema = #{
    "type": "object",
    "required": ["claims"],
    "properties": #{
        "claims": #{
            "type": "array",
            "maxItems": 3,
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
let topics = [
    "local-only and demo sessions are not enqueued, and outbox rows carry the signed-in account",
    "the essential-matrix third axis is the cross product of the first two",
    "a reference twin frame is marked TWIN and Record refuses it"
];
let jobs = [];
for topic in topics {
    let prompt = "Read docs/research/opencap-parity/README.md Wave 0 and the KineticCap sources. Topic: ";
    prompt += topic + ". Report at most 3 claims a reviewer can check under app/src. ";
    prompt += "Empty claims are valid only after you opened the files.";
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
    prompt += claim.claim + " File: " + claim.file + ". Set holds true only with a line you read.";
    checks.push(#{
        prompt: prompt,
        label: "check:" + claim.file,
        capability_mode: "read-only",
        output_schema: verdict_schema,
    });
}
let verdicts = parallel(checks);
let held = 0;
for verdict in verdicts {
    if verdict != () && verdict.success && verdict.output.holds == true && verdict.output.evidence != "" {
        held += 1;
    }
}
complete(#{ summary: held.to_string() + " claims held", holds: held, checked: claims.len() });
