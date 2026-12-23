package demo;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.*;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@SpringBootApplication @RestController @RequestMapping("/api")
public class TutoringApplication {
 private static final Map<String,List<String>> FIELDS=Map.of(
  "tutoring_categories",List.of("name","description"),
  "tutors",List.of("name","phone","qualification","experience","profile"),
  "tutoring_services",List.of("tutor_id","category_id","title","subject","grade_level","hourly_rate","lesson_format","description","status"),
  "tutoring_news",List.of("title","category","content","publisher","published_on"),
  "messages",List.of("sender","contact","content")
 );
 private final JdbcTemplate db;
 public TutoringApplication(JdbcTemplate db){this.db=db;}
 public static void main(String[] args){SpringApplication.run(TutoringApplication.class,args);}
 @GetMapping("/appointments") List<Map<String,Object>> appointments(){return db.queryForList("SELECT a.*,s.title AS service_title,s.tutor_id,t.name AS tutor_name FROM appointments a JOIN tutoring_services s ON s.id=a.service_id JOIN tutors t ON t.id=s.tutor_id ORDER BY a.id DESC");}
 @GetMapping("/{module}") List<Map<String,Object>> list(@PathVariable String module){fields(module);return db.queryForList("SELECT * FROM "+module+" ORDER BY id DESC");}
 @PostMapping("/{module}") @ResponseStatus(HttpStatus.CREATED) void create(@PathVariable String module,@RequestBody Map<String,Object> in){List<String> cols=fields(module);List<Object> vals=new ArrayList<>();for(String c:cols)vals.add(validate(c,in.get(c)));verify(cols,vals);if(module.equals("tutoring_services")){if(!"approved".equals(db.queryForObject("SELECT audit_status FROM tutors WHERE id=?",String.class,vals.get(0))))throw error(HttpStatus.CONFLICT,"教员尚未通过审核");}String marks=String.join(",",Collections.nCopies(cols.size(),"?"));db.update("INSERT INTO "+module+" ("+String.join(",",cols)+") VALUES ("+marks+")",vals.toArray());}
 @PostMapping("/appointments") @ResponseStatus(HttpStatus.CREATED) void apply(@RequestBody Map<String,Object> in){long service=identifier(in.get("service_id"));if(db.queryForList("SELECT s.id FROM tutoring_services s JOIN tutors t ON t.id=s.tutor_id WHERE s.id=? AND s.status='open' AND t.audit_status='approved'",service).isEmpty())throw error(HttpStatus.CONFLICT,"家教信息暂不可预约");db.update("INSERT INTO appointments(service_id,student_name,contact,preferred_on,message) VALUES(?,?,?,?,?)",service,text(in.get("student_name"),80),text(in.get("contact"),80),date(in.get("preferred_on")),text(in.get("message"),1000));}
 @PostMapping("/tutors/{id}/audit") void audit(@PathVariable long id,@RequestBody Map<String,String> in){String status=in.get("status");if(!List.of("approved","rejected").contains(status))throw error(HttpStatus.BAD_REQUEST,"审核状态无效");if(db.update("UPDATE tutors SET audit_status=? WHERE id=? AND audit_status='pending'",status,id)==0)throw error(HttpStatus.CONFLICT,"教员不存在或已审核");}
 @PostMapping("/appointments/{id}/take") void take(@PathVariable long id,@RequestBody Map<String,Object> in){long tutor=identifier(in.get("tutor_id"));String next=String.valueOf(in.get("status"));Map<String,Object> row;try{row=db.queryForMap("SELECT a.status,s.tutor_id FROM appointments a JOIN tutoring_services s ON s.id=a.service_id WHERE a.id=?",id);}catch(Exception e){throw error(HttpStatus.NOT_FOUND,"预约不存在");}if(((Number)row.get("tutor_id")).longValue()!=tutor)throw error(HttpStatus.FORBIDDEN,"该预约不属于当前教员");String current=row.get("status").toString();boolean allowed=current.equals("pending")&&List.of("accepted","declined").contains(next)||current.equals("accepted")&&next.equals("completed");if(!allowed)throw error(HttpStatus.CONFLICT,"预约状态不能这样变更");if(db.update("UPDATE appointments SET status=? WHERE id=? AND status=?",next,id,current)==0)throw error(HttpStatus.CONFLICT,"预约状态已变化");}
 @PutMapping("/{module}/{id}") void edit(@PathVariable String module,@PathVariable long id,@RequestBody Map<String,Object> in){if(module.equals("messages"))throw error(HttpStatus.METHOD_NOT_ALLOWED,"留言保留记录");List<String> cols=fields(module);List<Object> vals=new ArrayList<>();for(String c:cols)vals.add(validate(c,in.get(c)));verify(cols,vals);vals.add(id);String set=String.join(",",cols.stream().map(c->c+"=?").toList());if(db.update("UPDATE "+module+" SET "+set+" WHERE id=?",vals.toArray())==0)throw error(HttpStatus.NOT_FOUND,"记录不存在");}
 @DeleteMapping("/{module}/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) void delete(@PathVariable String module,@PathVariable long id){if(module.equals("messages"))throw error(HttpStatus.METHOD_NOT_ALLOWED,"留言记录保留历史");fields(module);if(db.update("DELETE FROM "+module+" WHERE id=?",id)==0)throw error(HttpStatus.NOT_FOUND,"记录不存在");}
 private void verify(List<String> cols,List<Object> vals){for(int i=0;i<cols.size();i++){String table=cols.get(i).equals("category_id")?"tutoring_categories":cols.get(i).equals("tutor_id")?"tutors":null;if(table!=null&&db.queryForList("SELECT id FROM "+table+" WHERE id=?",vals.get(i)).isEmpty())throw error(HttpStatus.BAD_REQUEST,"关联记录不存在");}}
 private List<String> fields(String m){List<String> f=FIELDS.get(m);if(f==null)throw error(HttpStatus.NOT_FOUND,"模块不存在");return f;}
 private Object validate(String c,Object v){if(c.endsWith("_on"))return date(v);if(c.endsWith("_id"))return identifier(v);if(c.equals("hourly_rate")){try{BigDecimal n=new BigDecimal(String.valueOf(v));if(n.signum()>=0&&n.scale()<=2)return n;}catch(NumberFormatException ignored){}throw error(HttpStatus.BAD_REQUEST,"课时费用须为非负金额且最多两位小数");}if(c.equals("status")&&!List.of("open","paused").contains(v))throw error(HttpStatus.BAD_REQUEST,"家教信息状态无效");int max=switch(c){case "profile","description"->1500;case "content"->2000;case "experience"->800;case "title"->150;default->120;};if(v instanceof String s&&!s.isBlank()&&s.strip().length()<=max)return s.strip();throw error(HttpStatus.BAD_REQUEST,"必填字段为空或长度超限");}
 private long identifier(Object v){try{long n=Long.parseLong(String.valueOf(v));if(n>0)return n;}catch(NumberFormatException ignored){}throw error(HttpStatus.BAD_REQUEST,"请选择有效关联记录");}
 private LocalDate date(Object v){try{return LocalDate.parse(String.valueOf(v));}catch(DateTimeParseException e){throw error(HttpStatus.BAD_REQUEST,"日期格式无效");}}
 private String text(Object v,int max){if(v instanceof String s&&!s.isBlank()&&s.strip().length()<=max)return s.strip();throw error(HttpStatus.BAD_REQUEST,"必填文本为空或长度超限");}
 private ResponseStatusException error(HttpStatus s,String m){return new ResponseStatusException(s,m);}
 @ExceptionHandler(ResponseStatusException.class) ResponseEntity<Map<String,String>> problem(ResponseStatusException e){return ResponseEntity.status(e.getStatus()).body(Map.of("error",e.getReason()));}
 @ExceptionHandler(DataIntegrityViolationException.class) @ResponseStatus(HttpStatus.CONFLICT) Map<String,String> conflict(){return Map.of("error","关联资料无效或数据库约束不满足");}
}
