# Synopsis:
# Turn the exception that stopped a program into an error_raised event, then
# one error_frame_added event for each place in the entry file that was running.

# Usage:
# awk -v entry=Main.scala -f bin/program_errors.awk error-output

# Awks differ in how gsub reads a backslash in the replacement, so this builds the result one character at a time.
function escape(field,    out, i, c) {
    out = ""
    for (i = 1; i <= length(field); i++) {
        c = substr(field, i, 1)
        if (c == "\\") out = out "\\\\"
        else if (c == "\t") out = out "\\t"
        else if (c == "\r") out = out "\\r"
        else if (c == "\n") out = out "\\n"
        else out = out c
    }
    return out
}

# Turns the JVM's name for a method into the name in the Scala source:
#   Main$package$.first              -> first        (a top-level def)
#   Robot$.step                      -> Robot.step   (a def in object Robot)
#   Main$package$.main$$anonfun$1    -> main         (a lambda inside main)
function scala_name(name) {
    sub(/^([^.]*\.)*[^.$]*\$package\$\./, "", name)
    sub(/\$\$anonfun\$.*/, "", name)
    gsub(/\$\./, ".", name)
    return name
}

/^Exception in thread "main" / {
    exception = substr($0, length("Exception in thread \"main\" ") + 1)
    raw = $0
    in_exception = 1
    in_frames = 0
    frames = 0
    previous = ""
    next
}

in_exception && /^\tat / {
    in_frames = 1
    raw = raw "\n" $0
    jvm_name = $0
    sub(/^\tat /, "", jvm_name)
    sub(/\(.*/, "", jvm_name)
    if (match($0, /\([^()]*:[0-9]+\)$/)) {
        place = substr($0, RSTART + 1, RLENGTH - 2)
        line = place
        sub(/.*:/, "", line)
        sub(/:[0-9]+$/, "", place)
        # `@main def run` adds a class `run` with a `main` method that calls it. It is not in the student's code.
        generated = previous ~ /\$package\$\.[^.$]+$/ && jvm_name == substr(previous, index(previous, "$package$.") + 10) ".main"
        name = scala_name(jvm_name)
        # A lambda's frame and the frame of the def around it have the same name, and often the same line.
        repeated = frames > 0 && frame_names[frames] == name && frame_lines[frames] == line
        if (place == entry && !generated && !repeated && jvm_name !~ /\$adapted$/) {
            frames++
            frame_lines[frames] = line
            frame_names[frames] = name
        }
    }
    previous = jvm_name
    next
}

in_exception && !in_frames {
    exception = exception "\n" $0
    raw = raw "\n" $0
    next
}

in_exception && in_frames {
    # The frames end at the first line that is not one, such as "Caused by:".
    in_exception = 0
}

END {
    if (exception != "") {
        # The first line is the type, then a colon and the message.
        type = exception
        sub(/:.*/, "", type)
        message = substr(exception, length(type) + 1)
        sub(/^: /, "", message)
        line = frames > 0 ? frame_lines[1] : ""
        event = "@error_raised\truntime\t" line "\t" escape(type) "\t" escape(message)
        if (frames > 0) event = event "\tfile\t" entry
        print event "\traw\t" escape(raw)
        for (i = 1; i <= frames; i++) {
            print "@error_frame_added\t" frame_lines[i] "\t" entry "\t" escape(frame_names[i])
        }
    }
}
