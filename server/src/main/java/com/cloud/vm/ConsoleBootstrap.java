// Licensed to the Apache Software Foundation (ASF) under one
// or more contributor license agreements.  See the NOTICE file
// distributed with this work for additional information
// regarding copyright ownership.  The ASF licenses this file
// to you under the Apache License, Version 2.0 (the
// "License"); you may not use this file except in compliance
// with the License.  You may obtain a copy of the License at
//
//   http://www.apache.org/licenses/LICENSE-2.0
//
// Unless required by applicable law or agreed to in writing,
// software distributed under the License is distributed on an
// "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
// KIND, either express or implied.  See the License for the
// specific language governing permissions and limitations
// under the License.
package com.cloud.vm;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import org.apache.commons.codec.digest.Sha2Crypt;
import org.mindrot.jbcrypt.BCrypt;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.representer.Representer;

import com.cloud.exception.InvalidParameterValueException;
import com.cloud.uservm.UserVm;
import com.cloud.utils.crypt.DBEncryptionUtil;
import com.cloud.vm.dao.VMInstanceDetailsDao;

/** Render only the provider's private copy. Never update a registered script or VM userData. */
public final class ConsoleBootstrap {
    static final String KEY = "mold.console.bootstrap.v1";
    private static final String GENERATED = "mold.console.result.v1";
    private static final Set<String> LINUX = Set.of("debian", "ubuntu", "rocky", "almalinux", "cloud-user", "fedora", "sles");
    private static final Set<String> OTHER = Set.of("openbsd", "netbsd", "freebsd", "omnios", "solaris10", "solaris11");
    private static final Pattern CONFLICT = Pattern.compile("(?im)^(?:password|passwd|chpasswd|lock_passwd|ssh_pwauth\\s*:\\s*(?:true|yes|on|1))\\s*(?::|$)|\\b(?:chpasswd|usermod|passwd|chpass)\\b");
    private final String profile;
    private final String hash;

    ConsoleBootstrap(String profile, String hash) {
        if (!LINUX.contains(profile) && !OTHER.contains(profile)) {
            throw new InvalidParameterValueException("Unknown console account profile");
        }
        this.profile = profile;
        this.hash = hash;
    }

    static ConsoleBootstrap prepare(String binding, String checksum, String provider, String password, String data, boolean confirmed) {
        if (!Set.of("ConfigDrive", "VirtualRouter").contains(provider == null ? "" : provider)) {
            throw new InvalidParameterValueException("Console initialization requires UserData via ConfigDrive or VirtualRouter on the default network");
        }
        if (checksum != null && checksum.startsWith("{SHA-256}")) {
            checksum = checksum.substring("{SHA-256}".length());
        }
        if (checksum == null || !checksum.matches("[0-9a-fA-F]{64}") || binding == null
                || binding.indexOf(':') <= 0 || binding.indexOf(':') != binding.lastIndexOf(':') || !binding.endsWith(":" + checksum)) {
            throw new InvalidParameterValueException("No matching console profile for this template checksum");
        }
        String profile = binding.substring(0, binding.indexOf(':'));
        if (password == null || !password.matches("[!-~]{8,64}")) {
            throw new InvalidParameterValueException("Use 8-64 printable ASCII characters without spaces");
        }
        if (data != null && !data.isEmpty() && !confirmed) {
            throw new InvalidParameterValueException("Confirm that user data does not change the console account");
        }
        String hash = profile.equals("netbsd") || profile.equals("openbsd")
                ? BCrypt.hashpw(password, BCrypt.gensalt(12)).replace("$2a$", "$2b$")
                : Sha2Crypt.sha512Crypt(password.getBytes(StandardCharsets.UTF_8));
        ConsoleBootstrap result = new ConsoleBootstrap(profile, hash);
        result.render(data);
        return result;
    }

    void save(VMInstanceDetailsDao dao, UserVm user, String generated) {
        String prefix = user.getUuid() + ":";
        dao.addDetail(user.getId(), KEY, DBEncryptionUtil.encrypt(prefix + profile + ":" + hash), false);
        if (generated != null) {
            dao.addDetail(user.getId(), GENERATED, DBEncryptionUtil.encrypt(prefix + generated), false);
        }
    }

    private static String read(VMInstanceDetailsDao dao, long id, String uuid, String key) {
        VMInstanceDetailVO detail = dao.findDetail(id, key);
        if (detail == null || detail.isDisplay()) {
            return null;
        }
        String value = DBEncryptionUtil.decrypt(detail.getValue());
        return value.startsWith(uuid + ":") ? value.substring(uuid.length() + 1) : null;
    }

    static void result(VMInstanceDetailsDao dao, UserVm vm) {
        String value = read(dao, vm.getId(), vm.getUuid(), GENERATED);
        if (value != null) {
            dao.removeDetail(vm.getId(), GENERATED);
            ((UserVmVO) vm).setPassword(value);
        }
    }

    public static String forProvider(VMInstanceDetailsDao dao, long id, String uuid, String data) {
        String value = read(dao, id, uuid, KEY);
        if (value == null) {
            return data;
        }
        String[] fields = value.split(":", 2);
        return new ConsoleBootstrap(fields[0], fields[1]).render(data);
    }

    private static InvalidParameterValueException unsupported() {
        return new InvalidParameterValueException("Unsupported or conflicting user data. Keep script management or remove console account changes");
    }

    String render(String encoded) {
        String script;
        try {
            script = encoded == null ? "" : new String(Base64.getDecoder().decode(encoded), StandardCharsets.UTF_8).replace("\r\n", "\n");
        } catch (IllegalArgumentException e) {
            throw unsupported();
        }
        if (script.contains("\u0000") || script.contains("\ufffd") || CONFLICT.matcher(script).find()) {
            throw unsupported();
        }
        String merged;
        if (profile.startsWith("solaris") || script.startsWith("#!")) {
            merged = shell(script);
        } else {
            merged = cloudConfig(script);
        }
        byte[] bytes = merged.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > 32768) {
            throw new InvalidParameterValueException("Combined console and user data exceeds 32 KiB");
        }
        return Base64.getEncoder().encodeToString(bytes);
    }

    private String cloudConfig(String script) {
        if (script.isBlank()) {
            script = "#cloud-config\n";
        }
        if (!script.startsWith("#cloud-config\n") || Pattern.compile("(?m)^(?:---|\\.\\.\\.|<<:|merge_how:|merge_type:)").matcher(script).find()) {
            throw unsupported();
        }
        Map<?, ?> config = parse(script);
        if (config.containsKey("users")) {
            Object users = config.get("users");
            if (!(users instanceof List) || !((List<?>) users).contains("default")) {
                throw unsupported();
            }
            for (Object user : (List<?>) users) {
                if ("default".equals(user)) {
                    continue;
                }
                if (!(user instanceof Map) || !(((Map<?, ?>) user).get("name") instanceof String)
                        || profile.equals(((Map<?, ?>) user).get("name"))) {
                    throw unsupported();
                }
            }
        }
        if (config.keySet().stream().anyMatch(k -> !(k instanceof String) || Set.of("password", "passwd", "chpasswd", "lock_passwd").contains(k))
                || config.containsKey("ssh_pwauth") && !Boolean.FALSE.equals(config.get("ssh_pwauth"))) {
            throw unsupported();
        }
        String input = script.endsWith("\n") ? script : script + "\n";
        if (profile.equals("freebsd")) {
            String command = "  - |\n    pw usermod freebsd -H 0 <<'END'\n    " + hash + "\n    END\n";
            if (config.containsKey("runcmd")) {
                if (!input.contains("\nruncmd:\n  - ")) {
                    throw unsupported();
                }
                input = input.replace("\nruncmd:\n", "\nruncmd:\n" + command);
            } else {
                input += "runcmd:\n" + command;
            }
        }
        String merged = input + "chpasswd:\n  expire: false\n  users:\n    - name: " + profile
                + "\n      password: '" + hash + "'\n      type: hash\n";
        if (!parse(merged).containsKey("chpasswd")) {
            throw unsupported();
        }
        return merged;
    }

    private static Map<?, ?> parse(String yaml) {
        LoaderOptions options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(0);
        try {
            DumperOptions dump = new DumperOptions();
            Object root = new Yaml(new SafeConstructor(options), new Representer(dump), dump, options).load(yaml);
            return root == null ? Map.of() : (Map<?, ?>) root;
        } catch (RuntimeException e) {
            throw unsupported();
        }
    }

    private String shell(String script) {
        if (script.isBlank()) {
            script = "#!/bin/sh\n";
        }
        if (!script.startsWith("#!/bin/sh\n") && !script.startsWith("#!/bin/bash\n")) {
            throw unsupported();
        }
        int offset = script.indexOf('\n') + 1;
        String command;
        if (LINUX.contains(profile)) {
            command = "chpasswd -e <<'MOLD_ACCOUNT' || exit 1\n" + profile + ":" + hash + "\nMOLD_ACCOUNT\n";
        } else if (profile.startsWith("solaris")) {
            command = "/usr/bin/python3 -I - <<'PY_MOLD' || exit 1\n"
                    + "import os, pathlib, tempfile\np=pathlib.Path('/etc/shadow')\nrows=p.read_text().splitlines()\n"
                    + "i,=[i for i,r in enumerate(rows) if r.startswith('solaris:')]\na=rows[i].split(':')\na[1]='" + hash + "'\n"
                    + "rows[i]=':'.join(a)\ns=p.stat()\nwith tempfile.NamedTemporaryFile('w',dir='/etc',delete=False) as f:\n"
                    + "    f.write('\\n'.join(rows)+'\\n')\n    os.fchown(f.fileno(),s.st_uid,s.st_gid)\n"
                    + "    os.fchmod(f.fileno(),s.st_mode & 0o777)\n    f.flush()\n    os.fsync(f.fileno())\nos.replace(f.name,p)\nPY_MOLD\n";
        } else {
            throw unsupported();
        }
        return script.substring(0, offset) + command + script.substring(offset);
    }
}
