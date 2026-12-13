import json
import os
import pathlib
import pwd
import grp
import shutil
import subprocess
import sys
import tempfile
import time
import zipfile

BASE = pathlib.Path('/www/wwwroot/oa.ummtec.com')
BACKUP_DIR = BASE / 'backups' / 'project-code'
STATUS_DIR = BACKUP_DIR / 'restore-status'
SERVICE = 'oa-umm-back'
MAX_ARCHIVE_BYTES = 3 * 1024 * 1024 * 1024


def safe_name(name):
    import re
    return bool(re.fullmatch(r'umm-oa-code-backup-[0-9]{8}-[0-9]{4}(?:-[0-9]{2})?(?:-before-restore(?:-[0-9]{2})?)?(?:-[a-f0-9]{8})?\.zip', name))


def write_status(request_id, state, message=''):
    www = pwd.getpwnam('www')
    group = grp.getgrnam('www')
    STATUS_DIR.mkdir(parents=True, exist_ok=True)
    payload = json.dumps({'state': state, 'message': message}, ensure_ascii=False)
    fd, temporary = tempfile.mkstemp(prefix='.status-', dir=str(STATUS_DIR))
    try:
        with os.fdopen(fd, 'w', encoding='utf-8') as stream:
            stream.write(payload)
        os.chown(temporary, www.pw_uid, group.gr_gid)
        os.chmod(temporary, 0o640)
        os.replace(temporary, STATUS_DIR / (request_id + '.json'))
    finally:
        try: os.unlink(temporary)
        except OSError: pass


def extract(archive, destination):
    total = 0
    seen = set()
    with zipfile.ZipFile(archive) as bundle:
        for item in bundle.infolist():
            name = item.filename.replace('\\', '/')
            if item.is_dir() or not (name.startswith('src/dist/') or name == 'back/umm-oa-back.jar'):
                raise RuntimeError('备份包包含不允许的路径')
            if name in seen: raise RuntimeError('备份包存在重复文件路径')
            seen.add(name)
            total += item.file_size
            if total > MAX_ARCHIVE_BYTES: raise RuntimeError('备份包解压大小超出限制')
            target = (destination / name).resolve()
            if destination.resolve() not in target.parents: raise RuntimeError('备份包路径无效')
            target.parent.mkdir(parents=True, exist_ok=True)
            with bundle.open(item) as source, target.open('wb') as output:
                shutil.copyfileobj(source, output, 1024 * 1024)
    if not (destination / 'src/dist/index.html').is_file() or not (destination / 'back/umm-oa-back.jar').is_file():
        raise RuntimeError('备份包缺少前端 dist 或后端 JAR')


def run(command, timeout=60):
    subprocess.run(command, check=True, timeout=timeout, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)


def healthy():
    for _ in range(45):
        if subprocess.run(['/usr/bin/curl', '-fsS', '--max-time', '3', 'http://127.0.0.1:18080/captchaImage'], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0:
            return True
        time.sleep(2)
    return False


def restore(request_id, name):
    archive = BACKUP_DIR / name
    if not safe_name(name) or not archive.is_file() or archive.is_symlink():
        raise RuntimeError('所选项目代码备份不存在')
    stage = pathlib.Path(tempfile.mkdtemp(prefix='.code-restore-', dir=str(BASE)))
    old_dist = stage / 'old-dist'
    old_jar = stage / 'old-jar.jar'
    dist = BASE / 'src/dist'
    jar = BASE / 'back/umm-oa-back.jar'
    stopped = False
    replaced = False
    try:
        extract(archive, stage / 'incoming')
        run(['/bin/systemctl', 'stop', SERVICE], 60)
        stopped = True
        if dist.exists(): os.replace(str(dist), str(old_dist))
        if jar.exists(): os.replace(str(jar), str(old_jar))
        os.replace(str(stage / 'incoming/src/dist'), str(dist))
        os.replace(str(stage / 'incoming/back/umm-oa-back.jar'), str(jar))
        www = pwd.getpwnam('www')
        group = grp.getgrnam('www')
        for root, dirs, files in os.walk(str(dist)):
            os.chown(root, www.pw_uid, group.gr_gid)
            for file in files: os.chown(os.path.join(root, file), www.pw_uid, group.gr_gid)
        os.chown(str(jar), www.pw_uid, group.gr_gid)
        os.chmod(str(jar), 0o644)
        replaced = True
        run(['/bin/systemctl', 'start', SERVICE], 60)
        stopped = False
        if not healthy(): raise RuntimeError('恢复后后端健康检查未通过')
        write_status(request_id, 'completed', '项目代码恢复完成')
    except Exception as error:
        try:
            run(['/bin/systemctl', 'stop', SERVICE], 45)
        except Exception: pass
        if old_dist.exists():
            if dist.exists(): shutil.rmtree(str(dist))
            os.replace(str(old_dist), str(dist))
        elif replaced and dist.exists():
            shutil.rmtree(str(dist))
        if old_jar.exists():
            if jar.exists(): jar.unlink()
            os.replace(str(old_jar), str(jar))
        elif replaced and jar.exists():
            jar.unlink()
        try:
            run(['/bin/systemctl', 'start', SERVICE], 45)
            healthy()
        except Exception: pass
        write_status(request_id, 'failed', str(error)[:1200])
    finally:
        shutil.rmtree(str(stage), ignore_errors=True)


def main():
    if len(sys.argv) != 3: raise SystemExit('Usage: project_code_restore_worker.py request-id backup-name')
    request_id, name = sys.argv[1:]
    import re
    if not re.fullmatch(r'[a-f0-9]{32}', request_id): raise SystemExit('Invalid request ID')
    try:
        restore(request_id, name)
    except Exception as error:
        write_status(request_id, 'failed', str(error)[:1200])
        raise SystemExit(1)


if __name__ == '__main__': main()
