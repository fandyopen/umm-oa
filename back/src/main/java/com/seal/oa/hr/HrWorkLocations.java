package com.seal.oa.hr;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.seal.oa.common.ApiException;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import java.io.IOException;
import java.util.List;

@Component
public class HrWorkLocations {
    public record Province(String name, List<String> cities) {}
    private final List<Province> provinces;

    public HrWorkLocations(ObjectMapper mapper) throws IOException {
        try (var input = new ClassPathResource("hr-work-locations.json").getInputStream()) {
            provinces = mapper.readValue(input, new TypeReference<List<Province>>() {});
        }
    }

    public List<Province> options() { return provinces; }

    /** Project sheets often omit 市. Only use an unambiguous match to initialize a new HR profile. */
    public record Workplace(String province, String city) {}

    public java.util.Optional<Workplace> findCity(String name) {
        if (name.isBlank()) return java.util.Optional.empty();
        Workplace result = null;
        for (var province : provinces) {
            for (String city : province.cities()) {
                String label = "市辖区".equals(city) ? province.name() : city;
                if (!label.equals(name) && !label.equals(name + "市")) continue;
                if (result != null) return java.util.Optional.empty();
                result = new Workplace(province.name(), city);
            }
        }
        return java.util.Optional.ofNullable(result);
    }

    public void validate(String province, String city) {
        if (provinces.stream().noneMatch(p -> p.name().equals(province) && p.cities().contains(city)))
            throw new ApiException(400, "请选择有效的工作地省份和所属城市");
    }
}
