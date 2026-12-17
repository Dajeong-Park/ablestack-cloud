<!--
 Licensed to the Apache Software Foundation (ASF) under one
 or more contributor license agreements.  See the NOTICE file
 distributed with this work for additional information
 regarding copyright ownership.  The ASF licenses this file
 to you under the Apache License, Version 2.0 (the
 "License"); you may not use this file except in compliance
 with the License.  You may obtain a copy of the License at

   http://www.apache.org/licenses/LICENSE-2.0

 Unless required by applicable law or agreed to in writing,
 software distributed under the License is distributed on an
 "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 KIND, either express or implied.  See the License for the
 specific language governing permissions and limitations
 under the License.
 -->

# CloudStack RPM and DEB packaging
This directory contains all the required scripts and tools needed to build RPM and DEB packages for Apache CloudStack.

These scripts are also used by the CloudStack team to build packages for the official release of CloudStack.

# Requirements
The RPM and DEB packages have dependencies on versions of specific libraries. Due to these dependencies the following distributions and their versions are supported by the packages.

* CentOS / RHEL: 7 and 8
* Rocky Linux: 9.7 validation path via GitHub Actions container build
* Debian 7 (Wheezy) and 8 (Jessy) (untested!)
* Ubuntu: 16.04 (Xenial), 18.04 (Bionic) and 20.04 (Focal)

# Building
Using the scripts in the *packaging* directory the RPM and DEB packages can be build.

## DEB
If you simply want to build packages go to the root directory of your CloudStack source code and run:

``dpkg-buildpackage``

This will build packages for the current distribution version you are running. If you run this on a Ubuntu 16.04 system the packages will be tailored for Ubuntu 16.04 and will not install on Ubuntu 14.04.

### Building cross-distribution
If you want to build packages for a different distribution run the *build-deb.sh* script. This will build packages with the current distribution as a suffix to the package names. E.g. *cloudstack-agent_4.9.0~xenial_all.deb*

Using a Docker image you can build packages for a distribution you are not running.

The following commands assume that the CloudStack source is present in **/tmp/cloudstack** on the system you are running these commands on.

``docker run -ti -v /tmp:/src ubuntu:16.04 /bin/bash -c "apt-get update && apt-get install -y dpkg-dev python debhelper openjdk-8-jdk genisoimage python-mysql.connector maven lsb-release devscripts && /src/cloudstack/packaging/build-deb.sh"``

``docker run -ti -v /tmp:/src ubuntu:14.04 /bin/bash -c "apt-get update && apt-get install -y dpkg-dev python debhelper openjdk-7-jdk genisoimage python-mysql.connector maven lsb-release devscripts && /src/cloudstack/packaging/build-deb.sh"``

``docker run -ti -v /tmp:/src ubuntu:22.04 /bin/bash -c "apt-get update && apt-get install -y software-properties-common &&apt-add-repository universe --yes && apt-get update && apt-get install -y dpkg-dev debhelper lsb-release devscripts openjdk-11-jdk libws-commons-util-java genisoimage libcommons-codec-java libcommons-httpclient-java liblog4j1.2-java maven python3 python3-mysql.connector python3-setuptools python-setuptools python3-openssl python3-dev libffi-dev build-essential libssl-dev libffi-dev fakeroot python-is-python3 && curl -sL https://deb.nodesource.com/setup_14.x | bash - && apt-get install -y nodejs &&  /src/cloudstack/packaging/build-deb.sh"``

The commands above will generate Ubuntu 14.04, 16.04, and 22.04 packages which you will find in */tmp* on your system after the build succeeds.

## RPM
The *package.sh* script can be used to build RPM packages for CloudStack. In the *packaging* script you can run the following command:

``./package.sh --pack oss --distribution centos7``

For Rocky Linux 9.7 validation, use the `rocky9` distribution alias. This currently reuses the existing EL8/CentOS 8 spec assets while running the package build inside a Rocky 9.7 environment:

``./package.sh --pack oss --distribution rocky9``

The recommended execution path for Rocky 9.7 is the serverless GitHub Actions workflow:

* `.github/workflows/rocky97-rpm.yml`

The workflow downloads the official Rocky 9.7 container archive, runs the package build inside that container, and uploads the generated RPMs as artifacts.

## Share the Mold portal certificate with local Grafana

When the bundled Grafana service is installed on the CCVM, Mold uses its existing
TLS paths when it issues a managed portal certificate:

* `/usr/share/ablestack/ablestack-wall/grafana/tls/wall.crt` (server certificate and chain)
* `/usr/share/ablestack/ablestack-wall/grafana/tls/wall.key` (server private key, mode `0600`)

No Mold setting or Grafana configuration changes are required when Grafana already
uses these paths. Before replacing the pair, Mold backs up the existing TLS
directory contents to a timestamped, root-only directory under
`/usr/share/ablestack/ablestack-wall/grafana/tls/.mold-tls-backups/`, excluding
previous backups, temporary files, and the lock. If the backup fails, Mold leaves
the previous Grafana TLS files in place. The Root CA
private key is not copied. Once the new pair is in place, Mold requests a restart
of `grafana-server` only if it is running. A normal Mold restart with no certificate
issuance leaves the files, backups, and Grafana untouched.

If Mold already has a valid managed keystore, initialize the Grafana files once as root
without renewing that certificate:

```sh
/usr/share/cloudstack-common/scripts/installer/ensure-https-keystore.sh --sync-grafana-tls
```

The command is also safe to rerun: if the files already match, it does not restart
Grafana. If publishing fails, the previous pair is restored and the same command
can be used to retry.

## Rotate a legacy Mold Root CA

On a new HTTPS installation, Mold generates `ABLESTACK Root CA` and issues the
`ABLESTACK Cloud Center VM` portal certificate. Both use `ABLESTACK` for the
organization and organizational unit.

An RPM upgrade does not rotate an existing Root CA. Changing a trusted CA can
interrupt connections from browsers, API clients, and Kubernetes components
that trust the previous CA. Schedule a maintenance window and plan to update
those trust stores (including the `mold-api-root-ca` ConfigMap where used).
After stopping Mold, run as root:

```sh
systemctl stop mold
/usr/share/cloudstack-common/scripts/installer/ensure-https-keystore.sh --rotate-legacy-root-ca
```

The command accepts only a Mold-managed portal keystore signed by a recognized
legacy Root CA. It backs up the CA and keystore to a private
`.mold-ca-backup.*` directory next to the keystore, then replaces them together.
It also updates Wall if its certificate was issued by that legacy CA; independent
Wall certificates are not changed. Once the command succeeds, start Mold, deploy
the new **public** Root CA certificate to the affected clients, and coordinate
certificate reprovisioning for CPVM and SSVM. The command does not restart system
VMs. If rotation reports a restore failure, restore the backed-up files before
starting Mold.
