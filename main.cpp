#include <Geode/Geode.hpp>
#include <Geode/modify/EditorUI.hpp>
#include <Geode/utils/async.hpp>
#include <Geode/utils/web.hpp>
#include <map>
#include <sstream>
using namespace geode::prelude;
using Counts = std::map<std::string,int>;
class $modify(DuoUI, EditorUI) {
    struct Fields {
        async::TaskHolder<web::WebResponse> task;
        Counts known;
        std::string url, code, pending;
        int rev=0;
        bool active=false, busy=false;
        CCLabelBMFont* label=nullptr;
    };
    bool init(LevelEditorLayer* layer) {
        if (!EditorUI::init(layer)) return false;
        auto menu=CCMenu::create();
        auto label=CCLabelBMFont::create("Duo","goldFont.fnt");
        m_fields->label=label;
        auto button=CCMenuItemSpriteExtra::create(label,this,menu_selector(DuoUI::toggleDuo));
        menu->addChild(button);
        menu->setScale(.48f);
        menu->setPosition({85.f,CCDirector::sharedDirector()->getWinSize().height-53.f});
        addChild(menu,100);
        schedule(schedule_selector(DuoUI::syncDuo),1.f);
        return true;
    }
    Counts scan() {
        Counts result;
        for(auto o:CCArrayExt<GameObject*>(m_editorLayer->m_objects)){
            auto s=o->getSaveString(m_editorLayer);
            if(s.ends_with(';')) s.pop_back();
            if(!s.empty()) ++result[s];
        }
        return result;
    }
    void stopDuo(std::string msg) {
        auto& f=*m_fields.operator->();
        f.active=false;
        f.label->setString("Duo");
        FLAlertLayer::create("Duo Editor",msg,"OK")->show();
    }
    void toggleDuo(CCObject*) {
        auto& f=*m_fields.operator->();
        if(f.busy) return;
        if(f.active){stopDuo("Disconnected. Save your copy locally.");return;}
        f.url=Mod::get()->getSettingValue<std::string>("server");
        f.code=Mod::get()->getSettingValue<std::string>("room");
        if(!f.code.empty() && m_editorLayer->m_objects->count()){
            stopDuo("Join from an empty level only.");return;
        }
        f.known.clear(); f.pending.clear(); f.rev=0; f.active=true;
        f.label->setString("Wait");
        syncDuo(0);
    }
    void syncDuo(float) {
        auto& f=*m_fields.operator->();
        if(!f.active || f.busy || m_editorLayer->m_playbackActive) return;
        if(!f.pending.empty()){
            if(f.pending.find('-')!=std::string::npos && (m_selectedObject || (m_selectedObjects && m_selectedObjects->count()))) {
                f.label->setString("Deselect");return;
            }
            std::istringstream input(f.pending);
            std::string line, additions;
            Counts remove;
            while(std::getline(input,line)){
                if(line.size()<4 || line[1]!='1' || line[2]!=',' || line.find(';')!=std::string::npos){
                    stopDuo("Invalid data.");return;
                }
                if(line[0]=='+'){additions+=line.substr(1)+";"; ++f.known[line.substr(1)];}
                else if(line[0]=='-'){++remove[line.substr(1)]; --f.known[line.substr(1)];}
                else {stopDuo("Invalid change.");return;}
            }
            std::vector<GameObject*> gone;
            for(auto o:CCArrayExt<GameObject*>(m_editorLayer->m_objects)){
                auto s=o->getSaveString(m_editorLayer);
                if(s.ends_with(';')) s.pop_back();
                if(remove[s]>0){--remove[s];gone.push_back(o);}
            }
            if(!gone.empty()){
                if(m_editorLayer->m_undoObjects) m_editorLayer->m_undoObjects->removeAllObjects();
                if(m_editorLayer->m_redoObjects) m_editorLayer->m_redoObjects->removeAllObjects();
                for(auto o:gone) m_editorLayer->removeObject(o,true);
            }
            if(!additions.empty()) m_editorLayer->createObjectsFromString(additions,true,false);
            f.pending.clear();
            f.label->setString(f.code.c_str());
        }
        if(m_editorLayer->m_objects->count()>2000){stopDuo("Limit 2000 objects.");return;}
        auto current=scan();
        std::string body=(f.code.empty()?"HOST":f.code)+" "+std::to_string(f.rev)+"\n";
        for(auto const& [s,n]:f.known)
            for(int i=current[s];i<n;++i) body+="-"+s+"\n";
        for(auto const& [s,n]:current)
            for(int i=std::max(0,f.known[s]);i<n;++i) body+="+"+s+"\n";
        f.known=std::move(current);
        f.busy=true;
        web::WebRequest req;
        req.bodyString(body);
        f.task.spawn(req.post(f.url+"/sync"),[this](web::WebResponse response){
            auto& state=*m_fields.operator->();
            state.busy=false;
            if(!response.ok()){stopDuo("Check server, room code or object limit.");return;}
            std::istringstream in(response.string().unwrapOr(""));
            std::string code;
            int rev;
            if(!(in>>code>>rev) || code.size()!=10 || rev<state.rev || in.get()!='\n'){
                stopDuo("Bad server response.");return;
            }
            state.code=code; state.rev=rev;
            std::getline(in,state.pending,'\0');
            state.label->setString(code.c_str());
        });
    }
};
