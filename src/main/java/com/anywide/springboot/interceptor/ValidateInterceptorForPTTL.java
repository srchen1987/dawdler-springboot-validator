package com.anywide.springboot.interceptor;
import java.io.PrintWriter;
import java.io.UnsupportedEncodingException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.concurrent.ConcurrentHashMap;

import org.apache.commons.fileupload.FileItem;
import org.apache.commons.fileupload.FileUploadException;
import org.apache.commons.fileupload.disk.DiskFileItemFactory;
import org.apache.commons.fileupload.servlet.ServletFileUpload;
import org.springframework.aop.support.AopUtils;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.multipart.MultipartHttpServletRequest;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;
import org.springframework.web.servlet.ModelAndView;

import com.anywide.dawdler.clientplug.web.util.JsonProcessUtil;
import com.anywide.springboot.annotation.RequestMappingAssist;
import com.anywide.springboot.filter.ValidateFilter.BodyReaderHttpServletRequestWrapper;

import club.dawdler.clientplug.web.validator.ValidateParser;
import club.dawdler.clientplug.web.validator.entity.ControlField;
import club.dawdler.clientplug.web.validator.entity.ControlValidator;
import club.dawdler.clientplug.web.validator.entity.ControlValidator.MappingFieldType;
import club.dawdler.clientplug.web.validator.webbind.ValidateResourceLoader;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
public class ValidateInterceptorForPTTL implements HandlerInterceptor {
	private static ConcurrentHashMap<Class, ControlValidator> validators = new ConcurrentHashMap<>();
	private static DiskFileItemFactory diskFileItemFactory = new DiskFileItemFactory();
	public static final String MIME_TYPE_JSON="application/json;charset=UTF-8";
	public static final String VALIDATEERROR="validate_error";
	static{
		diskFileItemFactory.setSizeThreshold(1024*1024);
	}
    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object o) throws Exception {
    	boolean doValidate=o instanceof HandlerMethod;
		if(doValidate){
			String tempError = null;
			HandlerMethod m = (HandlerMethod)o;
			RequestMappingAssist ra = m.getMethodAnnotation(RequestMappingAssist.class);
//			boolean jsonBody = request instanceof BodyReaderHttpServletRequestWrapper;//因为项目中有架构师用了alibaba的sandbox 导致这个包装类被替换了 所以用下面的代替
			String type = request.getHeader("Content-Type");
			boolean jsonBody = type!=null&&type.contains("application/json");
			Map<String, String> errors = new HashMap<String, String>();
			ControlValidator cv = null;
			Class clazz = AopUtils.getTargetClass(m.getBean());//防止有人把controller创建成了代理类影响读取class名
			cv = validators.get(clazz);
			if(cv==null){
				cv = ValidateResourceLoader.getControlValidator(clazz);
				if(cv==null)cv = new ControlValidator();
				ControlValidator preCv = validators.putIfAbsent(clazz, cv);
				if(preCv!=null)cv = preCv;
			}
			String uri = (String) request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE);
			if(uri==null)return true;
			Map params = parserRequest(jsonBody, request);
			if(params==null)params = new HashMap();
			Map<String, String> pathVariables = (Map<String, String>) request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
			Map<MappingFieldType, Map<String, ControlField>> allRules = new HashMap<>();
			Map<String, ControlField> paramFields = cv.getParamFields(uri);
			if(paramFields != null)
				allRules.put(MappingFieldType.param, paramFields);
			Map<String, ControlField> queryParamFields = cv.getQueryParamFields(uri);
			if(queryParamFields != null)
				allRules.put(MappingFieldType.queryParam, queryParamFields);
			Map<String, ControlField> headerFields = cv.getHeaderFields(uri);
			if(headerFields != null)
				allRules.put(MappingFieldType.header, headerFields);
			Map<String, ControlField> bodyFields = cv.getBodyFields(uri);
			if(bodyFields != null)
				allRules.put(MappingFieldType.body, bodyFields);
			Map<String, ControlField> pathVariableFields = cv.getPathVariableFields(uri);
			if(pathVariableFields != null)
				allRules.put(MappingFieldType.path, pathVariableFields);
			if(cv.getCookieFields(uri) != null)
				allRules.put(MappingFieldType.cookie, cv.getCookieFields(uri));
			boolean hasGenerate = false;
			StringBuffer jsSb = new StringBuffer();
			for(Entry<MappingFieldType, Map<String, ControlField>> rulesEntry : allRules.entrySet()){
				MappingFieldType fieldType = rulesEntry.getKey();
				Map<String, ControlField> rules = rulesEntry.getValue();
				if(rules==null)continue;
				for(Entry<String,ControlField> entry : rules.entrySet()){
					String key = entry.getKey();
					ControlField cf = entry.getValue();
					Object value = null;
					switch(fieldType){
						case body:
							value = params.get(cf.getFieldName());
							break;
						case param:
							value = params.get(cf.getFieldName());
							break;
						case queryParam:
							value = params.get(cf.getFieldName());
							break;
						case path:
							if(pathVariables!=null){
								value = pathVariables.get(cf.getFieldName());
							}
							break;
						case header:
							value = request.getHeader(cf.getFieldName());
							break;
						case cookie:
							jakarta.servlet.http.Cookie[] cookies = request.getCookies();
							if(cookies!=null){
								for(jakarta.servlet.http.Cookie ck : cookies){
									if(ck.getName().equals(cf.getFieldName())){
										value = ck.getValue();
										break;
									}
								}
							}
							break;
					}
					String error = ValidateParser.validate(cf.getFieldExplain(),value,cf.getRules());
					if(error!=null) {
						if(tempError==null)tempError = error;
						errors.put(key,error);
					}
				}
				if(!hasGenerate && ra!=null && ra.generateValidator() && (fieldType == MappingFieldType.param || fieldType == MappingFieldType.queryParam)){
					hasGenerate = true;
					Collection<ControlField> cc = rules.values();
					List list = new ArrayList();
					for(Iterator<ControlField> it = cc.iterator();it.hasNext();){
						Map map = new LinkedHashMap();
						ControlField cf = it.next();
						map.put("id",cf.getFieldName());
						map.put("viewName",cf.getFieldExplain());
						map.put("validateRule",cf.getRules());
						list.add(map);
					}
					if(jsSb.length()>0) {
						jsSb.append(",");
					}
					jsSb.append(JsonProcessUtil.beanToJson(list).replace("[", "").replace("]", ""));
				}
			}
			if(hasGenerate && jsSb.length()>0){
				StringBuffer sb = new StringBuffer("sir_validate.addRule([");
				sb.append(jsSb);
				sb.append("]);\n");
				sb.append("sir_validate.buildFormValidate($formid);");
				System.out.println("######################################");
				System.out.println(sb.toString());
				System.out.println("######################################");
			}
			if(!errors.isEmpty()) {
				if(ra!=null&&ra.input()!=null&&!ra.input().trim().equals("")){
					request.setAttribute(VALIDATEERROR, errors);
					request.getRequestDispatcher(ra.input()).forward(request, response);
				}else{
					response.setContentType(MIME_TYPE_JSON);
					PrintWriter out =  response.getWriter();
					Map map = new HashMap<>();
					map.put(VALIDATEERROR, errors);
					map.put("message",tempError);
					out.print(JsonProcessUtil.beanToJson(map));
					out.flush();
					out.close();
				}
				return false;
			}
		}
		return true;
    }

    @Override
    public void postHandle(HttpServletRequest httpServletRequest, HttpServletResponse httpServletResponse, Object o, ModelAndView modelAndView) throws Exception {

    }

    @Override
    public void afterCompletion(HttpServletRequest httpServletRequest, HttpServletResponse httpServletResponse, Object o, Exception e) throws Exception {

    }
    private static Map parserRequest(boolean jsonType, HttpServletRequest request) throws FileUploadException, UnsupportedEncodingException {
		Map params = new HashMap();
		if (jsonType) {
			if(request.getClass().isAssignableFrom(BodyReaderHttpServletRequestWrapper.class)) {//原因同上，因为一个架构师用了阿里的 sandbox 正常不需要判断这个 
				BodyReaderHttpServletRequestWrapper rw = (BodyReaderHttpServletRequestWrapper) request;
				Map map = JsonProcessUtil.jsonToBean(rw.getBody(),HashMap.class);
				if(map!=null) {
					params.putAll(request.getParameterMap());
					params.putAll(map);
				}else {
					params = request.getParameterMap();
				}
			}else {//这种情况就 我实现的request包装类又被com.alibaba.jvm.sandbox.repater.plugin.http.wrapper.WrapperRequest包装了一层 更奇葩的是他下面也搞了个getBody方法！
				try {
					Method method = request.getClass().getMethod("getBody", null);//其他情况不考虑了  这个就是为了pttl准备的类  以上那个WrapperRequest 因为没有导入sandboxjar所以用反射了（反射稍微影响写性能没做缓存 改的急 日后优化）
					String body = (String) method.invoke(request, null);
					Map map = JsonProcessUtil.jsonToBean(body,HashMap.class);
					if(map!=null) {
						params.putAll(request.getParameterMap());
						params.putAll(map);
					}else {
						params = request.getParameterMap();
					}
				} catch (NoSuchMethodException | SecurityException | IllegalAccessException | IllegalArgumentException | InvocationTargetException e) {
				}
			}
		}else {
			boolean isMultipart = ServletFileUpload.isMultipartContent(request);
			if (isMultipart) {
				if (request instanceof MultipartHttpServletRequest) {
					MultipartHttpServletRequest re = (MultipartHttpServletRequest) request;
					params = re.getParameterMap();
				} else {
					ServletFileUpload upload = new ServletFileUpload(diskFileItemFactory);
					List items = upload.parseRequest(request);
					Iterator iterator = items.iterator();
					Map fileParams = new HashMap();
					while (iterator.hasNext()) {
						FileItem item = (FileItem) iterator.next();
						if (!item.isFormField()) {
							if ((item.getSize() > 0 && item.getName() != null && !item
									.getName().trim().equals(""))) {
								List list = (List) fileParams.get(item
										.getFieldName());
								if (list == null) {
									list = new ArrayList();
									fileParams.put(item.getFieldName(), list);
								}
								list.add(item);
							}
						} else {
							String fieldName = item.getFieldName();
							List list = (List) params.get(fieldName);
							if (list == null) {
								list = new ArrayList();
								params.put(fieldName, list);
							}
							list.add(item.getString("utf-8"));
						}
					}
				}
			} else {
				params = request.getParameterMap();
			}
		}
		return params;
    }

}
